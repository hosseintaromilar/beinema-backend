package com.coupleai.coupleai.beinema.counseling;

import com.coupleai.coupleai.beinema.Entity.AssessmentAssignment;
import com.coupleai.coupleai.beinema.Entity.User;
import com.coupleai.coupleai.beinema.Exception.QuestionAnswerException;
import com.coupleai.coupleai.beinema.Repository.AssessmentAssignmentRepository;
import com.coupleai.coupleai.beinema.Repository.ChatRoomAgentRepository;
import com.coupleai.coupleai.beinema.Repository.ChatRoomParticipantRepository;
import com.coupleai.coupleai.beinema.Repository.ChatRoomRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Versioned, opt-in assessment bank. Raw responses are only returned to their owner. */
@Service
@RequiredArgsConstructor
public class AssessmentService {
    public record Completion(Map<String, Object> view, boolean jointReadyNow, String assessmentId) {}
    private final AssessmentCatalog catalog;
    private final AssessmentAssignmentRepository assignments;
    private final ChatRoomRepository rooms;
    private final ChatRoomParticipantRepository participants;
    private final ChatRoomAgentRepository agents;
    private final CounselingConfig config;
    private final ObjectMapper mapper;

    @Value("${beinema.assessments.enabled:false}")
    private boolean enabled;

    public boolean enabled() { return enabled; }

    public Optional<AssessmentCatalog.Definition> definitionForDecision(String id) {
        return id == null ? Optional.empty() : catalog.find(id.toLowerCase(java.util.Locale.ROOT));
    }

    @Transactional(readOnly = true)
    public String forDirector(Long roomId) {
        if (!enabled) return "";
        StringBuilder out = new StringBuilder("\n[ASSESSMENT_BANK]\n");
        var activeUsers = participants.findAllByChatRoom(rooms.findById(roomId).orElseThrow()).stream()
                .filter(p -> p.isActiveMember()).map(p -> p.getUser()).toList();
        var activeIds = activeUsers.stream().map(User::getId).toList();
        for (var d : catalog.all()) {
            var rows = latestRows(roomId, d.id(), activeIds).stream()
                    .filter(a -> !"WITHDRAWN".equals(a.getStatus())).toList();
            long completed = rows.stream().filter(a -> "COMPLETED".equals(a.getStatus())).count();
            var viewer = activeUsers.isEmpty() ? null : activeUsers.get(0);
            var summary = viewer == null ? Optional.<Map<String, Object>>empty() : sharedSummary(roomId, d.id(), viewer);
            out.append(d.id()).append(" | ").append(d.title()).append(" | ")
                    .append(rows.isEmpty() ? "NOT_GIVEN" : completed == 0 ? "IN_PROGRESS" : summary.isPresent() ? "JOINT_READY" : "PRIVATE_OR_WAITING")
                    .append('\n');
            summary.ifPresent(value -> out.append("joint_summary: ").append(value).append('\n'));
            if (activeUsers.size() == 1) {
                rows.stream().filter(a -> "COMPLETED".equals(a.getStatus())
                                && a.getUserId().equals(viewer.getId()))
                        .findFirst().ifPresent(a -> out.append("single_person_result: ")
                                .append(personalResult(definition(a), answers(a))).append('\n'));
            }
        }
        out.append("Choose at most one relevant NOT_GIVEN assessment at a natural pause. Use kit_test with its id. "
                + "Once both participants complete it, joint_summary is available to both without an extra sharing step. "
                + "Never diagnose or give a compatibility percentage. Private responses are not available here.\n");
        return out.toString();
    }

    private void room(Long roomId, User user) {
        if (!enabled || agents.findActiveAgentBotIds(roomId).stream().noneMatch(config::isKitWorkflow))
            throw error("ASSESSMENT_UNAVAILABLE", HttpStatus.NOT_FOUND, "این ارزیابی در دسترس نیست.");
        var room = rooms.findById(roomId).orElseThrow(() -> error("ROOM_NOT_FOUND", HttpStatus.NOT_FOUND, "گفتگو پیدا نشد."));
        if (participants.findByChatRoomAndUser(room, user).filter(p -> p.isActiveMember()).isEmpty())
            throw error("NOT_MEMBER", HttpStatus.FORBIDDEN, "دسترسی به این گفتگو نداری.");
    }

    private AssessmentCatalog.Definition definition(String id) {
        return catalog.find(id).orElseThrow(() -> error("ASSESSMENT_NOT_FOUND", HttpStatus.NOT_FOUND, "آزمون پیدا نشد."));
    }

    private AssessmentCatalog.Definition definition(AssessmentAssignment row) {
        try {
            return mapper.readValue(row.getDefinitionJson(), AssessmentCatalog.Definition.class);
        } catch (Exception e) {
            throw new IllegalStateException("Unreadable assessment definition", e);
        }
    }

    private AssessmentAssignment own(Long roomId, String publicId, User user, boolean lock) {
        room(roomId, user);
        AssessmentAssignment row = (lock ? assignments.findByPublicIdForUpdate(publicId) : assignments.findByPublicId(publicId))
                .orElseThrow(() -> error("ASSESSMENT_NOT_FOUND", HttpStatus.NOT_FOUND, "آزمون پیدا نشد."));
        if (!row.getChatRoomId().equals(roomId) || !row.getUserId().equals(user.getId()))
            throw error("NOT_OWNER", HttpStatus.FORBIDDEN, "پاسخ‌های این آزمون خصوصی‌اند.");
        return row;
    }

    private static QuestionAnswerException error(String code, HttpStatus status, String message) {
        return new QuestionAnswerException(code, status, message);
    }

    private Map<String, Object> answers(AssessmentAssignment row) {
        try {
            return mapper.readValue(row.getResponsesJson(), new TypeReference<>() {});
        } catch (Exception e) {
            throw new IllegalStateException("Unreadable assessment answers", e);
        }
    }

    private void store(AssessmentAssignment row, Map<String, Object> values) {
        try {
            row.setResponsesJson(mapper.writeValueAsString(values));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot store assessment answers", e);
        }
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> catalog(Long roomId, User user) {
        room(roomId, user);
        return catalog.all().stream().map(d -> Map.<String, Object>of(
                "id", d.id(), "title", d.title(), "count", d.items().size(),
                "version", d.version(), "validationStatus", d.validationStatus())).toList();
    }

    /** A dashboard index built from this user's assignments; no partner's raw answers are loaded. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> dashboard(User user) {
        if (!enabled) return List.of();
        return assignments.findAllByUserIdOrderByIdDesc(user.getId()).stream()
                .filter(row -> !"WITHDRAWN".equals(row.getStatus()))
                .filter(row -> rooms.findById(row.getChatRoomId()).isPresent())
                .map(row -> {
                    AssessmentCatalog.Definition d = definition(row);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", row.getPublicId());
                    item.put("roomId", row.getChatRoomId());
                    item.put("roomTitle", rooms.findById(row.getChatRoomId()).orElseThrow().getTitle());
                    item.put("assessmentId", d.id());
                    item.put("title", d.title());
                    item.put("kind", d.kind());
                    item.put("status", row.getStatus());
                    item.put("answered", answers(row).size());
                    item.put("total", d.items().size());
                    item.put("version", d.version());
                    if ("COMPLETED".equals(row.getStatus())) {
                        item.put("result", personalResult(d, answers(row)));
                        sharedSummary(row.getChatRoomId(), d.id(), user)
                                .ifPresent(value -> item.put("jointSummary", value));
                    }
                    return item;
                }).toList();
    }

    /** Opens the bank's selected test privately for each currently active participant. */
    @Transactional
    public List<AssessmentAssignment> open(Long roomId, String assessmentId) {
        if (!enabled || agents.findActiveAgentBotIds(roomId).stream().noneMatch(config::isKitWorkflow)) return List.of();
        AssessmentCatalog.Definition d = definition(assessmentId);
        var room = rooms.findById(roomId).orElseThrow();
        List<AssessmentAssignment> opened = new ArrayList<>();
        for (var participant : participants.findAllByChatRoom(room)) {
            if (!participant.isActiveMember()) continue;
            Long userId = participant.getUser().getId();
            boolean already = assignments.findAllByChatRoomIdAndAssessmentIdOrderByIdDesc(roomId, assessmentId).stream()
                    .anyMatch(a -> a.getUserId().equals(userId) && !"WITHDRAWN".equals(a.getStatus()));
            if (already) continue;
            AssessmentAssignment row = new AssessmentAssignment();
            row.setPublicId(UUID.randomUUID().toString());
            row.setChatRoomId(roomId);
            row.setUserId(userId);
            row.setAssessmentId(d.id());
            row.setDefinitionVersion(d.version());
            row.setScoringVersion(d.scoringVersion());
            try { row.setDefinitionJson(mapper.writeValueAsString(d)); }
            catch (Exception e) { throw new IllegalStateException("Cannot snapshot assessment definition", e); }
            opened.add(assignments.save(row));
        }
        return opened;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> view(Long roomId, String publicId, User user) {
        AssessmentAssignment row = own(roomId, publicId, user, false);
        AssessmentCatalog.Definition d = definition(row);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.getPublicId());
        out.put("assessmentId", d.id());
        out.put("title", d.title());
        out.put("kind", d.kind());
        out.put("options", d.options());
        out.put("version", row.getDefinitionVersion());
        out.put("status", row.getStatus());
        out.put("items", d.items().stream().map(i -> Map.of("id", i.id(), "text", i.text(), "domain", i.domain())).toList());
        out.put("responses", answers(row));
        if ("COMPLETED".equals(row.getStatus())) out.put("result", personalResult(d, answers(row)));
        if ("EXPECTATIONS".equals(d.kind())) {
            Object sensitive = answers(row).get("EX24");
            if (sensitive instanceof Map<?, ?> response && response.get("value") instanceof Number n && n.intValue() <= 2)
                out.put("privateNotice", "اگر دربارهٔ حق نه گفتن یا فشار در صمیمیت نگرانی داری، لازم نیست در گفت‌وگوی مشترک درباره‌اش توضیح بدهی. می‌توانی جداگانه با فرد مطمئن یا متخصص صحبت کنی.");
        }
        out.put("visibilityNote", "EXPECTATIONS".equals(d.kind())
                ? "وقتی هر دو نفر پاسخ دهند، خلاصهٔ تفاوت موضوع‌ها برای هر دو نمایش داده می‌شود. پاسخ خام، اهمیت فردی و سؤال‌های EX08 و EX24 خصوصی می‌مانند."
                : "وقتی هر دو نفر پاسخ دهند، میانگین حوزه‌ها برای هر دو نمایش داده می‌شود. پاسخ تک‌سؤال‌ها خصوصی می‌مانند.");
        return out;
    }

    @Transactional
    public Map<String, Object> save(Long roomId, String publicId, String itemId, Map<String, Object> value, User user) {
        AssessmentAssignment row = own(roomId, publicId, user, true);
        if ("COMPLETED".equals(row.getStatus()) || "WITHDRAWN".equals(row.getStatus()))
            throw error("ASSESSMENT_CLOSED", HttpStatus.CONFLICT, "این آزمون بسته شده است.");
        AssessmentCatalog.Definition d = definition(row);
        if (d.items().stream().noneMatch(i -> i.id().equals(itemId)))
            throw error("ITEM_NOT_FOUND", HttpStatus.NOT_FOUND, "سؤال پیدا نشد.");
        Object raw = value.get("value");
        boolean skip = "SKIP".equals(raw) || "U".equals(raw) || "NA".equals(raw);
        int number = raw instanceof Number n ? n.intValue() : -1;
        if (skip) {
            if ("IPIP".equals(d.kind()) && !"SKIP".equals(raw))
                throw error("BAD_ANSWER", HttpStatus.BAD_REQUEST, "پاسخ نامعتبر است.");
            if ("EXPECTATIONS".equals(d.kind()) && "NA".equals(raw))
                throw error("BAD_ANSWER", HttpStatus.BAD_REQUEST, "پاسخ نامعتبر است.");
            if ("COMMUNICATION".equals(d.kind()) && "U".equals(raw))
                throw error("BAD_ANSWER", HttpStatus.BAD_REQUEST, "پاسخ نامعتبر است.");
        } else if (!(raw instanceof Integer) || number < 1 || number > 5) {
            throw error("BAD_ANSWER", HttpStatus.BAD_REQUEST, "پاسخ باید بین ۱ تا ۵ باشد.");
        }
        Map<String, Object> answers = answers(row);
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("value", raw);
        if ("EXPECTATIONS".equals(d.kind()) && !skip && value.get("importance") != null) {
            Object importance = value.get("importance");
            if (!(importance instanceof Integer n) || n < 1 || n > 3)
                throw error("BAD_IMPORTANCE", HttpStatus.BAD_REQUEST, "اهمیت نامعتبر است.");
            answer.put("importance", importance);
        }
        answers.put(itemId, answer);
        if ("EX09".equals(itemId)) {
            if ("U".equals(raw) || number == 1 || number == 2) {
                answers.put("EX10", Map.of("value", "SKIP", "auto", true));
            } else if (answers.get("EX10") instanceof Map<?, ?> previous && Boolean.TRUE.equals(previous.get("auto"))) {
                answers.remove("EX10");
            }
        }
        store(row, answers);
        row.setStatus("IN_PROGRESS");
        assignments.save(row);
        return view(roomId, publicId, user);
    }

    @Transactional
    public Completion complete(Long roomId, String publicId, User user) {
        // Serialize both participants' completions so the joint-ready transition occurs once.
        rooms.lockForReceipt(roomId).orElseThrow(() -> error("ROOM_NOT_FOUND", HttpStatus.NOT_FOUND, "گفتگو پیدا نشد."));
        AssessmentAssignment row = own(roomId, publicId, user, true);
        if ("COMPLETED".equals(row.getStatus()))
            return new Completion(view(roomId, publicId, user), false, row.getAssessmentId());
        if ("WITHDRAWN".equals(row.getStatus())) throw error("ASSESSMENT_CLOSED", HttpStatus.CONFLICT, "این آزمون بسته شده است.");
        AssessmentCatalog.Definition d = definition(row);
        if (!answers(row).keySet().containsAll(d.items().stream().map(AssessmentCatalog.Item::id).toList()))
            throw error("ASSESSMENT_INCOMPLETE", HttpStatus.BAD_REQUEST, "به همهٔ سؤال‌ها جواب بده یا آن‌ها را رد کن.");
        boolean alreadyJoint = sharedSummary(roomId, d.id(), user).isPresent();
        row.setStatus("COMPLETED");
        row.setCompletedAt(Instant.now());
        assignments.saveAndFlush(row);
        boolean jointReadyNow = !alreadyJoint && sharedSummary(roomId, d.id(), user).isPresent();
        return new Completion(view(roomId, publicId, user), jointReadyNow, d.id());
    }

    @Transactional
    public void withdraw(Long roomId, String publicId, User user) {
        AssessmentAssignment row = own(roomId, publicId, user, true);
        row.setResponsesJson("{}");
        row.setConsentAt(null);
        row.setConsentVersion(null);
        row.setStatus("WITHDRAWN");
        assignments.save(row);
    }

    static Map<String, Object> personalResult(AssessmentCatalog.Definition d, Map<String, Object> answers) {
        if ("EXPECTATIONS".equals(d.kind())) {
            return Map.of("assessmentId", d.id(), "version", d.version(), "scoringVersion", d.scoringVersion(),
                    "status", "COMPLETED",
                    "answered", answers.values().stream().filter(a -> a instanceof Map<?, ?> map && map.get("value") instanceof Number).count(),
                    "total", d.items().size());
        }
        Map<String, Object> domains = new LinkedHashMap<>();
        for (String domain : d.items().stream().map(AssessmentCatalog.Item::domain).distinct().toList()) {
            List<AssessmentCatalog.Item> items = d.items().stream().filter(i -> i.domain().equals(domain)).toList();
            List<Integer> values = new ArrayList<>();
            for (var item : items) {
                Object answer = answers.get(item.id());
                Object raw = answer instanceof Map<?, ?> map ? map.get("value") : null;
                if (raw instanceof Number n) values.add(item.reverse() ? 6 - n.intValue() : n.intValue());
            }
            Double mean = values.size() == items.size() ? values.stream().mapToInt(Integer::intValue).average().orElseThrow() : null;
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("answered", values.size());
            detail.put("total", items.size());
            detail.put("mean", mean);
            domains.put(domain, detail);
        }
        return Map.of("assessmentId", d.id(), "version", d.version(), "scoringVersion", d.scoringVersion(),
                "status", "COMPLETED", "domains", domains);
    }

    /** Only completed aggregate data; never raw responses or sensitive expectation items. */
    @Transactional(readOnly = true)
    public Optional<Map<String, Object>> sharedSummary(Long roomId, String assessmentId, User viewer) {
        if (!enabled) return Optional.empty();
        var chatRoom = rooms.findById(roomId).orElseThrow(() -> error("ROOM_NOT_FOUND", HttpStatus.NOT_FOUND, "گفتگو پیدا نشد."));
        if (participants.findByChatRoomAndUser(chatRoom, viewer).filter(p -> p.isActiveMember()).isEmpty())
            throw error("NOT_MEMBER", HttpStatus.FORBIDDEN, "دسترسی به این گفتگو نداری.");
        var activeIds = participants.findAllByChatRoom(chatRoom).stream()
                .filter(p -> p.isActiveMember()).map(p -> p.getUser().getId()).toList();
        if (activeIds.size() != 2) return Optional.empty();
        // The newest assignment is authoritative for each person. A withdrawn or
        // unfinished replacement must not expose an older completed result.
        List<AssessmentAssignment> rows = latestRows(roomId, assessmentId, activeIds).stream()
                .filter(a -> "COMPLETED".equals(a.getStatus())).toList();
        if (rows.size() != 2 || rows.get(0).getUserId().equals(rows.get(1).getUserId())) return Optional.empty();
        if (!rows.get(0).getDefinitionVersion().equals(rows.get(1).getDefinitionVersion())
                || rows.get(0).getScoringVersion() != rows.get(1).getScoringVersion()) return Optional.empty();
        AssessmentCatalog.Definition d = definition(rows.get(0));
        if ("EXPECTATIONS".equals(d.kind())) {
            Map<String, Object> first = answers(rows.get(0));
            Map<String, Object> second = answers(rows.get(1));
            List<Map<String, Object>> comparisons = new ArrayList<>();
            for (var item : d.items()) {
                if (item.id().equals("EX08") || item.id().equals("EX24")) continue;
                Object a = ((Map<?, ?>) first.get(item.id())).get("value");
                Object b = ((Map<?, ?>) second.get(item.id())).get("value");
                if (!(a instanceof Number x) || !(b instanceof Number y)) {
                    comparisons.add(Map.of("id", item.id(), "text", item.text(), "domain", item.domain(), "category", "UNRESOLVED"));
                    continue;
                }
                int gap = Math.abs(x.intValue() - y.intValue());
                int importanceA = importance(first.get(item.id()));
                int importanceB = importance(second.get(item.id()));
                comparisons.add(Map.of("id", item.id(), "text", item.text(), "domain", item.domain(),
                        "category", gap <= 1 ? "CLOSE" : gap == 2 ? "DIFFERENT" : "PROMINENT",
                        "priority", gap >= 2 && (importanceA == 3 || importanceB == 3)));
            }
            return Optional.of(Map.of("assessmentId", d.id(), "items", comparisons));
        }
        Map<String, Object> first = personalResult(d, answers(rows.get(0)));
        Map<String, Object> second = personalResult(d, answers(rows.get(1)));
        Map<?, ?> a = (Map<?, ?>) first.get("domains");
        Map<?, ?> b = (Map<?, ?>) second.get("domains");
        Map<String, Object> domains = new LinkedHashMap<>();
        for (Object name : a.keySet()) {
            Object meanA = ((Map<?, ?>) a.get(name)).get("mean");
            Object meanB = ((Map<?, ?>) b.get(name)).get("mean");
            Map<String, Object> comparison = new LinkedHashMap<>();
            comparison.put("first", meanA);
            comparison.put("second", meanB);
            comparison.put("difference", meanA instanceof Number x && meanB instanceof Number y
                    ? Math.abs(x.doubleValue() - y.doubleValue()) : null);
            domains.put(name.toString(), comparison);
        }
        return Optional.of(Map.of("assessmentId", d.id(), "domains", domains));
    }

    private List<AssessmentAssignment> latestRows(Long roomId, String assessmentId, List<Long> activeIds) {
        Map<Long, AssessmentAssignment> latest = new LinkedHashMap<>();
        assignments.findAllByChatRoomIdAndAssessmentIdOrderByIdDesc(roomId, assessmentId).stream()
                .filter(a -> activeIds.contains(a.getUserId()))
                .forEach(a -> latest.putIfAbsent(a.getUserId(), a));
        return new ArrayList<>(latest.values());
    }

    private static int importance(Object answer) {
        if (answer instanceof Map<?, ?> map && map.get("importance") instanceof Number n) return n.intValue();
        return 0;
    }
}
