package com.coupleai.coupleai.beinema.counseling;

import com.coupleai.coupleai.beinema.DTO.counseling.QuestionResponse;
import com.coupleai.coupleai.beinema.Entity.ChatRoom;
import com.coupleai.coupleai.beinema.Entity.ClarifyingQuestion;
import com.coupleai.coupleai.beinema.Entity.ClientIntent;
import com.coupleai.coupleai.beinema.Entity.DirectorDecisionRecord;
import com.coupleai.coupleai.beinema.Entity.Message;
import com.coupleai.coupleai.beinema.Enum.DecisionStatus;
import com.coupleai.coupleai.beinema.Enum.MessageSenderType;
import com.coupleai.coupleai.beinema.Repository.ChatRoomAgentRepository;
import com.coupleai.coupleai.beinema.Repository.ChatRoomRepository;
import com.coupleai.coupleai.beinema.Repository.DirectorDecisionRecordRepository;
import com.coupleai.coupleai.beinema.agents.AgentPacks;
import com.coupleai.coupleai.beinema.chat.ChatRealtimeService;
import com.coupleai.coupleai.beinema.chat.ChatRoomEventHub;
import com.coupleai.coupleai.beinema.chat.MessageServiceImpl;
import com.coupleai.coupleai.beinema.governance.GovernanceAction;
import com.coupleai.coupleai.beinema.governance.GovernanceDecision;
import com.coupleai.coupleai.beinema.governance.GovernanceTarget;
import com.coupleai.coupleai.beinema.governance.ParticipationPauseService;
import com.coupleai.coupleai.beinema.governance.QuestionMarkers;
import com.coupleai.coupleai.beinema.governance.KitMarkers;
import com.coupleai.coupleai.beinema.governance.ReplySegments;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Runs one counselor turn of the v3 pipeline:
 * <ol>
 *   <li>load the material (memory, intents, questions, messages, safety screen, rule cards);</li>
 *   <li>the director decides (JSON); one repair if the JSON is broken; one safety review
 *       if a strong safety cue was ignored; the safe fallback if it still fails;</li>
 *   <li>the platform validates and stores the decision and the memory in one transaction;</li>
 *   <li>governance is applied; a silent move only sends its small signal;</li>
 *   <li>the voice writes the words; a structured question is opened and delivered last.</li>
 * </ol>
 * The caller holds the room lock. Nothing the partners wrote is lost when a step fails.
 */
@Service
@RequiredArgsConstructor
public class TurnOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(TurnOrchestrator.class);

    private final TurnMaterialLoader loader;
    private final BrainGateway brain;
    private final CounselingConfig config;
    private final TurnPersistence persistence;
    private final QuestionService questionService;
    private final ChatRealtimeService chatRealtimeService;
    private final ChatRoomEventHub eventHub;
    private final ParticipationPauseService participationPauseService;
    private final ChatRoomRepository chatRoomRepository;
    private final ChatRoomAgentRepository chatRoomAgentRepository;
    private final DirectorDecisionRecordRepository decisionRepository;
    private final TurnInbox inbox;

    private static final long START_OVER_SECONDS = 10;
    static final String UNAVAILABLE_TEXT = com.coupleai.coupleai.beinema.ai.AiUnavailableException.TEXT;
    private static final long UNAVAILABLE_REPEAT_MILLIS = 10 * 60 * 1000L;
    private final java.util.Map<Long, Long> unavailableToldAt = new java.util.concurrent.ConcurrentHashMap<>();

    /** Absent in tests; only rooms with the kit use it. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private CoupleTestService coupleTests;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private AssessmentService assessmentBank;

    /** The lesson cards of the teaching form; absent in the tests that do not need it. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.coupleai.coupleai.beinema.teach.TeachCardService teachCards;

    /** Absent in tests; only the financial companion's rooms use it. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private FinanceService financeService;

    /** Absent in tests. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SessionEndCheckService endChecks;

    /** The lines shown while the counselor prepares its reply; optional (absent in the tests that build this by hand). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private StatusLineWriter statusLines;

    /** The companion's ticks; optional (absent in the tests that build this by hand). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.coupleai.coupleai.beinema.chat.MessageReceiptService receipts;

    /** Typing pauses between the parts of a turn; off in tests. */
    boolean pacing = true;

    /** Something to deliver: a part of the counselor's words, or the structured question. */
    public sealed interface Item permits TextItem, QuestionItem, CardItem {
    }

    public record TextItem(ReplySegments.Segment segment, boolean replyToTrigger) implements Item {
    }

    public record QuestionItem(Long questionId, String publicId, String text, List<QuestionOptions.Option> options)
            implements Item {
    }

    /** A card of the kit: a test or a lesson. */
    /** A card in its own message; visibleTo: only that member sees it (a lesson card), else everyone. */
    public record CardItem(String content, Long visibleTo) implements Item {
        public CardItem(String content) {
            this(content, null);
        }
    }

    /** remaining: what is delivered after the sender is released, with typing pauses. */
    public record Outcome(Long roomId, Long agentId, Long triggerId, List<Item> remaining, boolean delivered,
                          boolean failed, String error) {

        static Outcome nothing(Long roomId) {
            return new Outcome(roomId, null, null, List.of(), false, false, null);
        }
    }

    /**
     * One turn about the partners' new messages, or about a moment of the session
     * (it opened, a partner entered it) when nobody wrote: then there is no
     * trigger message and the counselor always speaks.
     */
    public Outcome runTurn(Long roomId) {
        return runTurn(roomId, true);
    }

    /** mayStartOver: once per run, a decision overtaken by new messages is dropped and made again with all of them. */
    private Outcome runTurn(Long roomId, boolean mayStartOver) {
        long startedAt = System.currentTimeMillis();
        expireStaleQuestions(roomId);
        TurnMaterial m = loader.load(roomId);
        long loadMs = System.currentTimeMillis() - startedAt;
        if (!m.hasNewMessages() && !m.hasMoment()) {
            return Outcome.nothing(roomId);
        }
        if (m.room() != null && m.room().getStatus() == com.coupleai.coupleai.beinema.Enum.ChatRoomStatus.ENDED) {
            // the owner ended the conversation for good: the counselor does not speak any more
            return Outcome.nothing(roomId);
        }
        Long trigger = m.triggerMessageId();
        if (trigger != null) {
            DirectorDecisionRecord existing = decisionRepository.findByChatRoomIdAndTriggerMessageId(roomId, trigger).orElse(null);
            if (existing != null && (existing.getStatus() == DecisionStatus.DONE || existing.getStatus() == DecisionStatus.FALLBACK)
                    && existing.getVoiceOutput() != null) {
                // already answered (a repeated request); never answer twice
                return Outcome.nothing(roomId);
            }
        }
        Long agentId = agentId(roomId);
        int lastSeen = m.fresh().stream().mapToInt(message -> message.getSequenceNumber() == null ? 0 : message.getSequenceNumber()).max().orElse(0);
        markSeen(roomId, lastSeen, false);
        // what the page says must be true: without a person's message there is nothing being read
        String written = m.fresh().stream()
                .filter(message -> message.getSenderType() == MessageSenderType.USER)
                .map(Message::getContent)
                .filter(text -> text != null && !text.isBlank())
                .collect(Collectors.joining("\n"));
        chatRealtimeService.publishAgentTyping(roomId, 9000, written.isEmpty() ? "opening" : "thinking");
        // a small sticker under the message at once, picked with the line; never while safety is in question
        boolean kit = m.tags() != null && m.tags().contains(ElikaKit.TAG);
        StatusLineWriter.Early early = !kit && trigger != null && !m.screen().high()
                && (m.snapshot().safety.level == null || "NONE".equals(m.snapshot().safety.level))
                ? new StatusLineWriter.Early(trigger, recentReactions(m.recent()))
                : null;
        if (statusLines != null && !written.isEmpty()) {
            // next to the real turn: a short line about what was just written
            statusLines.startFor(roomId, written, early);
        }

        // the gate: has going on here become pointless? Then they are asked, and nothing else happens
        // it runs beside the director, so it adds no waiting
        java.util.concurrent.CompletableFuture<ClosureGate.Verdict> gate = trigger != null && !written.isEmpty()
                && endChecks != null && !endChecks.askedInSession(roomId, m.sessionNumber())
                ? java.util.concurrent.CompletableFuture.supplyAsync(() -> ClosureGate.check(m, brain))
                : null;

        // 0. the session manager plans the session at its start and again every so often
        long plannerStarted = System.currentTimeMillis();
        String assessmentContext = "";
        if (kit && coupleTests != null) {
            assessmentContext += coupleTests.forDirector(m);
        }
        if (kit && assessmentBank != null && assessmentBank.enabled()) {
            assessmentContext += assessmentBank.forDirector(roomId);
        }
        SessionPlanner.refresh(m, brain, assessmentContext);
        long plannerMs = System.currentTimeMillis() - plannerStarted;

        // 1-2. decide
        java.time.LocalDateTime decisionStarted = java.time.LocalDateTime.now();
        String packet = DirectorPacketBuilder.build(m, null);
        packet += assessmentContext;
        boolean finance = m.tags() != null && m.tags().contains(FinanceKit.TAG) && financeService != null;
        if (finance) {
            packet += financeService.forDirector(m);
        }
        long directorStarted = System.currentTimeMillis();
        Decided decided = decide(m, packet);
        long directorMs = System.currentTimeMillis() - directorStarted;
        markSeen(roomId, lastSeen, true);
        ClosureGate.Verdict closing = gateVerdict(gate);
        if (closing != null) {
            return askToEnd(m, agentId, trigger, lastSeen, closing);
        }
        if (mayStartOver && trigger != null
                && loader.someoneWroteAfterBy(roomId, trigger, decisionStarted.plusSeconds(START_OVER_SECONDS))) {
            // someone wrote early in this decision: one reply to all of it. Later than that, starting over
            // would keep them waiting too long, so that message goes to the next turn.
            return runTurn(roomId, false);
        }
        DirectorDecision d = decided.decision();
        if (early != null && early.decide()) {
            // the early sticker is already under the message: it stays as the turn's only one, unless the
            // turn turned out to be about safety or a pause, where a cheerful sign does not belong
            if (d.action.startsWith("SAFETY_") || !"NONE".equals(d.gov)
                    || (d.safetyLevel != null && !"NONE".equals(d.safetyLevel))) {
                chatRealtimeService.clearReactionAndPublish(roomId, early.messageId());
            }
            d.react = null;
        }
        if (trigger == null && d.silent()) {
            // a moment of the session is never met with silence
            d.notes.add("moment: a silent decision became RESPOND");
            d.action = "RESPOND";
            d.route = "SPEAK";
            d.react = null;
            d.sticker = null;
            if (d.briefDo.isBlank()) {
                d.briefDo = "Welcome them briefly and say where the work stands.";
            }
        }

        if (!kit && d.lessonId != null && d.lessonId.startsWith(ElikaKit.LESSON_PREFIX)) {
            d.action = "RESPOND";
            d.lessonId = null;
        }
        if (kit && d.kitTest != null && !"DOSSIER".equals(d.kitTest)
                && "NONE".equals(d.safetyLevel) && "NONE".equals(d.gov)) {
            long remaining = Math.max(0, (long) m.minutesPlanned() - m.minutesUsed());
            int needed = ElikaAssessmentTiming.minimumMinutes(d.kitTest, assessmentBank);
            if (remaining < needed) {
                d.notes.add("kit: questionnaire deferred; remaining " + remaining + " min, needed " + needed);
                d.kitTest = null;
                d.action = "SUMMARIZE";
                d.route = "SPEAK";
                d.briefDo = "There is not enough session time to finish and interpret a questionnaire. "
                        + "Give a concrete summary of what was learned today, one important uncertainty, "
                        + "and say the questionnaire can be considered later if they want it.";
                d.briefMustNot.add("do not claim a questionnaire was sent or started");
            }
        }

        // 3. store decision and memory
        TurnPersistence.Stored stored = persistence.store(m, d, decided.status(), packet.length(), decided.raw(),
                decided.millis(), decided.error());
        publishQuestionChanges(m, stored.changedQuestions());

        // 4. governance and silence
        applyGovernance(roomId, d);
        if (d.silent()) {
            if (d.react != null) {
                chatRealtimeService.reactAndPublish(roomId, trigger, d.react);
            } else if (d.sticker != null) {
                chatRealtimeService.saveStickerAndPublish(roomId, agentId, d.sticker, trigger);
            }
            persistence.finish(stored.decisionId(), "", 0, List.of());
            inbox.processed(roomId, trigger, m.notes());
            return new Outcome(roomId, agentId, trigger, List.of(), true, false, null);
        }

        // a small sticker under the message being answered, before the reply itself
        if (d.react != null && trigger != null) {
            chatRealtimeService.reactAndPublish(roomId, trigger, d.react);
        }

        // 5. a lesson: the teacher fits it to the couple, then the voice says it; in the teaching form
        // it becomes a card for that one person and the voice only introduces it
        long lessonStarted = System.currentTimeMillis();
        LessonTeacher.Result taught = teachCard(m, d) ? null : LessonTeacher.prepare(m, d, brain);
        long lessonMs = System.currentTimeMillis() - lessonStarted;
        long voiceStarted = System.currentTimeMillis();

        // 6. the voice (still writing: keep the typing sign up for both partners)
        chatRealtimeService.publishAgentTyping(roomId, 9000, writingPhase(d));
        boolean nina = chatRoomAgentRepository.findActiveAgentBotIds(roomId).stream()
                .anyMatch(botId -> AgentPacks.byWorkflow(botId)
                        .map(pack -> "nina".equals(pack.slug())).orElse(false));
        String voicePacket = VoicePacketBuilder.forDecision(m, d, stored.readings(), config.getVoiceRecentMessages(), nina);
        String voiceRaw = "";
        long voiceMs = 0;
        VoiceOutputParser.Result out = null;
        for (int attempt = 0; attempt < 2 && (out == null || out.failed()); attempt++) {
            try {
                BrainGateway.Reply reply = brain.forRoom(m.room()).voice(voicePacket);
                voiceRaw = reply.text();
                voiceMs += reply.millis();
                out = VoiceOutputParser.parse(voiceRaw);
                if (!out.failed() && out.text().isBlank() && (out.questionText() == null || out.questionText().isBlank())) {
                    out = new VoiceOutputParser.Result("", null, Map.of(), false, "EMPTY", out.notes());
                }
            } catch (RuntimeException exception) {
                log.warn("Voice call failed in room {}: {}", roomId, exception.getMessage());
                out = new VoiceOutputParser.Result("", null, Map.of(), false, "CALL_FAILED: " + exception.getMessage(), List.of());
            }
        }
        // the reply must not hand their words back to them; if it does, the voice writes it once more
        String echoNote = null;
        if (out != null && !out.failed() && trigger != null) {
            List<String> theirs = m.fresh().stream()
                    .map(Message::getContent)
                    .filter(text -> text != null && !text.isBlank())
                    .toList();
            java.util.Optional<String> echo = EchoGuard.echoed(out.text(), theirs);
            if (echo.isPresent()) {
                String warning = "your first draft repeated their words «" + echo.get() + "»: never repeat, paraphrase or "
                        + "quote what they wrote or asked; go straight to the move; ";
                String again = voicePacket.contains("must_not=")
                        ? voicePacket.replaceFirst("must_not=", java.util.regex.Matcher.quoteReplacement("must_not=" + warning))
                        : voicePacket.replaceFirst("length=", java.util.regex.Matcher.quoteReplacement("must_not=" + warning + "\nlength="));
                try {
                    BrainGateway.Reply reply = brain.forRoom(m.room()).voice(again);
                    voiceMs += reply.millis();
                    VoiceOutputParser.Result rewritten = VoiceOutputParser.parse(reply.text());
                    boolean usable = !rewritten.failed()
                            && (!rewritten.text().isBlank() || (rewritten.questionText() != null && !rewritten.questionText().isBlank()));
                    if (usable) {
                        out = rewritten;
                        voiceRaw = reply.text();
                        echoNote = "echo: rewritten (it repeated «" + echo.get() + "»)";
                    }
                } catch (RuntimeException exception) {
                    log.warn("Voice rewrite failed in room {}: {}", roomId, exception.getMessage());
                }
            }
        }
        long checkStarted = System.currentTimeMillis();
        long voiceWallMs = checkStarted - voiceStarted;
        out = checkedVoice(m, d, voicePacket, out);
        if (out != null && !out.failed() && out.questionText() != null && !out.questionText().isBlank()) {
            // one question at a time: the card asks it, the words before it only lead in
            String leadIn = VoiceGuard.leadInFor(out.text(), out.questionText());
            if (!leadIn.equals(out.text().trim())) {
                List<String> trimmed = new ArrayList<>(out.notes() == null ? List.of() : out.notes());
                trimmed.add("a question before the card dropped: the card asks it");
                out = new VoiceOutputParser.Result(leadIn, out.questionText(), out.options(), out.questionBlock(),
                        out.error(), trimmed);
            }
        }
        long checkMs = System.currentTimeMillis() - checkStarted;
        // where the time of a turn went, to see what makes people wait
        log.info("Turn timing room {} ({}): load {} ms, planner {} ms, director {} ms, lesson {} ms, voice {} ms, checks {} ms, total {} ms",
                roomId, d.action, loadMs, plannerMs, directorMs, lessonMs, voiceWallMs, checkMs, System.currentTimeMillis() - startedAt);
        if (out == null || out.failed()) {
            if (stored.questionId() != null) {
                questionService.cancel(stored.questionId(), "the voice could not write it");
            }
            String error = out == null ? "VOICE_FAILED" : out.error();
            persistence.failVoice(roomId, stored.decisionId(), stored.previousProcessedMessageId(), voiceRaw, voiceMs, error);
            tellUnavailable(roomId);
            if (trigger == null) {
                // a moment is not tried again on every later turn
                inbox.processed(roomId, null, m.notes());
            }
            return new Outcome(roomId, agentId, trigger, List.of(), false, true, error);
        }

        // 7. deliver
        List<String> notes = new ArrayList<>(out.notes());
        if (echoNote != null) {
            notes.add(echoNote);
        }
        if (taught != null) {
            notes.add(taught.note() + " (" + taught.millis() + " ms)");
        }
        Long addresseeId = PartnerRole.isPartner(d.addressee) ? m.userIdOf(d.addressee) : null;
        if (trigger != null && addresseeId != null && loader.personWroteAfter(roomId, addresseeId, trigger)) {
            // the person this reply speaks to wrote again meanwhile: the next turn answers them with everything
            if (stored.questionId() != null) {
                questionService.cancel(stored.questionId(), "the addressee wrote again before it was shown");
            }
            persistence.finish(stored.decisionId(), voiceRaw, voiceMs, List.of("not delivered: the addressee wrote again"));
            inbox.processed(roomId, trigger, m.notes());
            return new Outcome(roomId, agentId, trigger, List.of(), false, false, null);
        }
        if (trigger != null && loader.anyDeleted(m.fresh())) {
            // they took back what this reply answers: it is never shown; what is left of their words gets a turn of its own
            if (stored.questionId() != null) {
                questionService.cancel(stored.questionId(), "what it answered was deleted");
            }
            persistence.finish(stored.decisionId(), voiceRaw, voiceMs, List.of("not delivered: what it answered was deleted"));
            if (loader.allDeleted(m.fresh())) {
                inbox.processed(roomId, trigger, m.notes());
                return new Outcome(roomId, agentId, trigger, List.of(), false, false, null);
            }
            persistence.rewind(roomId, stored.previousProcessedMessageId());
            return mayStartOver ? runTurn(roomId, false) : new Outcome(roomId, agentId, trigger, List.of(), false, false, null);
        }
        List<Item> items = items(m, d, stored, out, notes);
        if (trigger != null && modeOpen(m)) {
            // alone or with the partner is not chosen yet: its two buttons come again under the reply
            items.add(new CardItem(com.coupleai.coupleai.beinema.governance.KitMarkers.content(
                    com.coupleai.coupleai.beinema.governance.KitMarkers.MODE, "mode-" + roomId, "")));
            notes.add("session mode not chosen: its buttons again");
        }
        if (trigger == null && m.notes().stream().anyMatch(note -> note.messageId() == null
                && note.text().contains("PARTNER_CONSENTED"))) {
            // the thank-you after consent is one paragraph, never a run of short messages
            items = oneParagraph(items);
        }
        // a lesson card goes to its one reader in any companion that teaches; the rest of the kit is Elika's
        if (kit || d.teachCardId != null) {
            addKitCards(m, d, items, notes);
        }
        if (kit && d.kitTest != null && !"DOSSIER".equals(d.kitTest) && d.teachCardId == null
                && "NONE".equals(d.safetyLevel) && "NONE".equals(d.gov)) {
            items = kitTestCardsFirst(items);
            if (items.isEmpty()) {
                notes.add("kit: selected questionnaire had no deliverable card");
                items = new ArrayList<>(List.of(new TextItem(new ReplySegments.Segment(
                        "کارت پرسش‌نامهٔ جدید این نوبت باز نشد. فعلاً گفت‌وگومون رو ادامه بدیم.", 0), false)));
            }
        }
        if (finance && !m.receiptInTurn()) {
            addFinanceCards(m, d, items, notes);
        }
        persistence.finish(stored.decisionId(), voiceRaw, voiceMs, notes);
        inbox.processed(roomId, trigger, m.notes());
        if (items.isEmpty()) {
            return new Outcome(roomId, agentId, trigger, List.of(), false, false, null);
        }
        if (trigger != null && items.get(0) instanceof TextItem first && !first.replyToTrigger()
                && loader.someoneWroteAfter(roomId, trigger)) {
            // a partner wrote while the counselor was thinking: show what this reply answers
            items.set(0, new TextItem(first.segment(), true));
        }
        deliver(roomId, agentId, trigger, items.get(0));
        return new Outcome(roomId, agentId, trigger, new ArrayList<>(items.subList(1, items.size())), true, false, null);
    }

    /** The last few stickers put under their messages, so the next one can be a different one. */
    static List<String> recentReactions(List<Message> recent) {
        List<String> tokens = recent.stream()
                .map(Message::getAgentReaction)
                .filter(token -> token != null && !token.isBlank())
                .toList();
        return tokens.subList(Math.max(0, tokens.size() - 4), tokens.size());
    }

    /** People are not left guessing: once in a while, a line in the room that the companion cannot answer now. */
    private void tellUnavailable(Long roomId) {
        long now = System.currentTimeMillis();
        Long last = unavailableToldAt.get(roomId);
        if (last != null && now - last < UNAVAILABLE_REPEAT_MILLIS) {
            return;
        }
        unavailableToldAt.put(roomId, now);
        chatRealtimeService.saveSystemAndPublish(roomId, UNAVAILABLE_TEXT);
    }

    /** Written Persian or saying it all again: the voice writes it once more; a repeat that stays is not sent. */
    private VoiceOutputParser.Result checkedVoice(TurnMaterial m, DirectorDecision d, String packet, VoiceOutputParser.Result out) {
        if (out == null || out.failed() || !"NONE".equals(d.safetyLevel) || !"NONE".equals(d.gov)) {
            return out;
        }
        String said = out.text() + " " + (out.questionText() == null ? "" : out.questionText());
        List<String> earlier = m.recent().stream()
                .filter(message -> message.getSenderType() == MessageSenderType.AGENT)
                .map(MessageTexts::visible)
                .toList();
        earlier = earlier.subList(Math.max(0, earlier.size() - 4), earlier.size());
        boolean repeated = VoiceGuard.repeats(said, earlier);
        java.util.Optional<String> written = VoiceGuard.written(said);
        // before a reading is confirmed the companion gets to know them: advice slipped into the words is held
        boolean holdAdvice = !"ADVISE".equals(d.phase) && !DecisionValidator.ADVICE_ACTIONS.contains(d.action);
        java.util.Optional<String> advice = holdAdvice ? VoiceGuard.advises(out.text()) : java.util.Optional.empty();
        if (!repeated && written.isEmpty() && advice.isEmpty()) {
            return out;
        }
        String warning = (repeated ? "your draft repeated what you said earlier: say only what is new; " : "")
                + (written.isPresent() ? "your draft used written Persian («" + written.get() + "»): every sentence must be spoken Persian; " : "")
                + (advice.isPresent() ? "your draft gave advice («" + advice.get() + "») but nothing is diagnosed and confirmed yet: "
                + "no suggestion, tip, step or «بهتره»; only understand, guess and ask; " : "");
        String again = packet.contains("must_not=")
                ? packet.replaceFirst("must_not=", java.util.regex.Matcher.quoteReplacement("must_not=" + warning))
                : packet.replaceFirst("length=", java.util.regex.Matcher.quoteReplacement("must_not=" + warning + "\nlength="));
        VoiceOutputParser.Result rewritten = null;
        try {
            rewritten = VoiceOutputParser.parse(brain.forRoom(m.room()).voice(again).text());
        } catch (RuntimeException exception) {
            log.warn("Voice check failed in room {}: {}", m.roomId(), exception.getMessage());
        }
        boolean usable = rewritten != null && !rewritten.failed()
                && (!rewritten.text().isBlank() || (rewritten.questionText() != null && !rewritten.questionText().isBlank()));
        VoiceOutputParser.Result best = usable ? rewritten : out;
        if (holdAdvice && VoiceGuard.advises(best.text()).isPresent()) {
            String kept = VoiceGuard.withoutAdvice(best.text());
            if (!kept.isBlank() || (best.questionText() != null && !best.questionText().isBlank())) {
                List<String> notes = new ArrayList<>(best.notes() == null ? List.of() : best.notes());
                notes.add("advice before a confirmed reading cut from the words");
                best = new VoiceOutputParser.Result(kept, best.questionText(), best.options(), best.questionBlock(),
                        best.error(), notes);
            }
        }
        if (m.triggerMessageId() != null && best.questionText() == null
                && VoiceGuard.repeats(best.text(), earlier)) {
            return new VoiceOutputParser.Result("", null, Map.of(), false, null, List.of("not sent: it only repeated earlier words"));
        }
        return best;
    }

    private static ClosureGate.Verdict gateVerdict(java.util.concurrent.CompletableFuture<ClosureGate.Verdict> gate) {
        if (gate == null) {
            return null;
        }
        try {
            // it ran beside the director; if it is still not done, people do not wait for it: it runs again next turn
            return gate.get(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception exception) {
            return null;
        }
    }

    /** Ends the turn with the question on a card, with no director and no voice. */
    private Outcome askToEnd(TurnMaterial m, Long agentId, Long trigger, int lastSeen, ClosureGate.Verdict closing) {
        Long roomId = m.roomId();
        markSeen(roomId, lastSeen, true);
        DirectorDecision d = DecisionValidator.fallback("BOTH", "closure gate: " + closing.reason());
        d.action = "WAIT";
        d.route = "SILENT";
        d.react = null;
        d.sticker = null;
        d.notes.add("closure gate: " + closing.reason());
        TurnPersistence.Stored stored = persistence.store(m, d, DecisionStatus.DONE, 0, closing.reason(), closing.millis(), null);
        persistence.finish(stored.decisionId(), "", 0, List.of("asked whether to end"));
        inbox.processed(roomId, trigger, m.notes());
        String publicId = endChecks.open(roomId, m.sessionNumber()).getPublicId();
        chatRealtimeService.saveAgentAndPublish(roomId, agentId, KitMarkers.content(KitMarkers.END_CHECK, publicId, closing.question()));
        return new Outcome(roomId, agentId, trigger, List.of(), true, false, null);
    }

    /** The rest of the counselor's turn, after the sender has been released. */
    public void deliverRemaining(Outcome outcome) {
        if (outcome == null) {
            return;
        }
        for (Item item : outcome.remaining()) {
            long typing = item instanceof TextItem text
                    ? MessageServiceImpl.pacingMillis(text.segment())
                    : item instanceof QuestionItem question
                    ? Math.min(5200L, 1200L + question.text().length() * 30L)
                    : 1200L;
            chatRealtimeService.publishAgentTyping(outcome.roomId(), typing, item instanceof QuestionItem ? "question" : "continuing");
            if (pacing) {
                sleep(typing);
            }
            deliver(outcome.roomId(), outcome.agentId(), outcome.triggerId(), item);
        }
    }

    // ------------------------------------------------------------------ steps

    private record Decided(DirectorDecision decision, DecisionStatus status, String raw, long millis, String error) {
    }

    /** Ticks never get in the way of a turn. */
    private void markSeen(Long roomId, int sequence, boolean read) {
        if (receipts == null || sequence <= 0) {
            return;
        }
        try {
            receipts.companionReached(roomId, sequence, read);
        } catch (RuntimeException exception) {
            log.warn("No receipt for room {}: {}", roomId, exception.toString());
        }
    }

    /** The stage shown while the voice writes, from what was really decided: only a card is surely a question. */
    static String writingPhase(DirectorDecision d) {
        return switch (d.action == null ? "" : d.action) {
            case "ASK_CLARIFYING" -> "question";
            case "TEACH" -> "lesson";
            default -> "writing";
        };
    }

    private Decided decide(TurnMaterial m, String packet) {
        DecisionValidator.Context ctx = context(m);
        StringBuilder raw = new StringBuilder();
        long millis = 0;
        try {
            // a turn that is getting complicated goes to the director that thinks first; if that lane is
            // missing or fails, the quick director decides as always
            BrainGateway.Reply reply = null;
            DirectorOutputParser.Result parsed = null;
            String deepReason = DeepTurn.reason(m);
            if (deepReason != null) {
                try {
                    reply = brain.forRoom(m.room()).director(DeepTurn.deep(packet));
                    parsed = DirectorOutputParser.parse(reply.text());
                    log.info("Deep turn in room {} ({}): {} ms, {}", m.roomId(), deepReason, reply.millis(),
                            parsed.ok() ? "ok" : parsed.error());
                } catch (RuntimeException exception) {
                    log.warn("Deep director failed in room {}: {}", m.roomId(), exception.getMessage());
                }
                if (reply != null) {
                    raw.append("----- deep (").append(deepReason).append(") -----\n").append(reply.text()).append('\n');
                    millis += reply.millis();
                }
                if (parsed == null || !parsed.ok()) {
                    reply = null;
                    parsed = null;
                }
            }
            if (reply == null) {
                reply = brain.forRoom(m.room()).director(packet);
                raw.append(reply.text());
                millis += reply.millis();
                parsed = DirectorOutputParser.parse(reply.text());
            }
            if (!parsed.ok() && !"DIRECTOR_FAILED".equals(parsed.error())) {
                BrainGateway.Reply repair = brain.forRoom(m.room()).director(DirectorPacketBuilder.build(m,
                        "REPAIR: " + parsed.error() + ". Return the same decision as one valid JSON object. Your previous output was:\n"
                                + clip(reply.text(), 6000)));
                raw.append("\n----- repair -----\n").append(repair.text());
                millis += repair.millis();
                parsed = DirectorOutputParser.parse(repair.text());
            }
            if (!parsed.ok()) {
                return new Decided(DecisionValidator.fallback(m.defaultAddressee(), parsed.error()), DecisionStatus.FALLBACK,
                        raw.toString(), millis, parsed.error());
            }
            DirectorDecision decision = DecisionValidator.validate(parsed.root(), ctx);
            if (m.screen().high() && DecisionValidator.rank(decision.safetyLevel) == 0) {
                String cues = m.screen().cues().stream()
                        .map(cue -> cue.category() + " \"" + cue.phrase() + "\" in #" + cue.messageId())
                        .collect(Collectors.joining("; "));
                BrainGateway.Reply review = brain.forRoom(m.room()).director(DirectorPacketBuilder.build(m,
                        "SAFETY_REVIEW: the screen found " + cues + " and your decision set safety level NONE. "
                                + "Look at those messages again. If it is a real signal, decide with the safety rules; "
                                + "if it is not, keep your decision and say why in safety.note."));
                raw.append("\n----- safety review -----\n").append(review.text());
                millis += review.millis();
                DirectorOutputParser.Result again = DirectorOutputParser.parse(review.text());
                if (again.ok()) {
                    DirectorDecision reviewed = DecisionValidator.validate(again.root(), ctx);
                    if (DecisionValidator.rank(reviewed.safetyLevel) > 0) {
                        reviewed.notes.add("safety review raised the level to " + reviewed.safetyLevel);
                        decision = reviewed;
                    } else {
                        decision.notes.add("safety_mismatch: strong cue kept at NONE after review: " + reviewed.safetyNote);
                    }
                } else {
                    decision.notes.add("safety_mismatch: the safety review could not be read");
                }
            }
            return new Decided(decision, DecisionStatus.DONE, raw.toString(), millis, null);
        } catch (RuntimeException exception) {
            log.warn("Director call failed in room {}: {}", m.roomId(), exception.getMessage());
            return new Decided(DecisionValidator.fallback(m.defaultAddressee(), "CALL_FAILED"), DecisionStatus.FALLBACK,
                    raw.toString(), millis, "CALL_FAILED: " + exception.getMessage());
        }
    }

    DecisionValidator.Context context(TurnMaterial m) {
        Map<Long, DecisionValidator.IntentView> intents = new LinkedHashMap<>();
        for (ClientIntent intent : m.intents()) {
            intents.put(intent.getId(), new DecisionValidator.IntentView(intent.getId(), intent.getParticipantRole(),
                    intent.getStatus().name(), intent.getEpistemic() == null ? "INFERRED" : intent.getEpistemic().name()));
        }
        Map<Long, DecisionValidator.QuestionView> open = new LinkedHashMap<>();
        for (ClarifyingQuestion question : m.openQuestions()) {
            open.put(question.getId(), new DecisionValidator.QuestionView(question.getId(), question.getParticipantRole()));
        }
        return new DecisionValidator.Context(
                m.partnerRoles(),
                m.defaultAddressee(),
                m.looseTextsByRole(),
                m.roleByMessageId(),
                intents,
                open,
                m.snapshot().plans.stream().map(plan -> plan.id).collect(Collectors.toSet()),
                (int) m.questionsThisSession(),
                config.getQuestionsPerSession(),
                m.screen().high(),
                m.snapshot().safety.level,
                m.reachedStages(),
                m.hasNewMessages()
        );
    }

    private List<Item> items(TurnMaterial m, DirectorDecision d, TurnPersistence.Stored stored, VoiceOutputParser.Result out,
                             List<String> notes) {
        List<Item> items = new ArrayList<>();
        if (!out.text().isBlank()) {
            ReplySegments.Parsed parsed = ReplySegments.parse(out.text());
            for (int index = 0; index < parsed.segments().size(); index++) {
                items.add(new TextItem(parsed.segments().get(index), index == 0 && parsed.replyToTrigger()));
            }
        }
        if (stored.questionId() == null) {
            if (out.questionBlock() && out.questionText() != null && !out.questionText().isBlank()) {
                notes.add("voice wrote a question block without a structured question; sent as text");
                items.add(new TextItem(new ReplySegments.Segment(out.questionText(), 0), false));
            }
            return items;
        }
        // the structured question
        List<QuestionOptions.Option> options = null;
        String refusal = null;
        if (!out.questionBlock() || out.questionText() == null || out.questionText().isBlank()) {
            refusal = "the voice did not write the question block";
        } else if ("CONFIRM".equals(d.question.type)) {
            options = QuestionOptions.forConfirm(stored.readings().keySet().iterator().next());
        } else {
            Map<Long, String> labels = new LinkedHashMap<>();
            for (Long intentId : stored.readings().keySet()) {
                String label = out.options().get("i" + intentId);
                if (label != null && !label.isBlank()) {
                    labels.put(intentId, PersianText.clip(label, 120));
                }
            }
            if (labels.size() < 2) {
                refusal = "the voice wrote " + labels.size() + " usable options";
            } else {
                options = QuestionOptions.forChoose(labels);
            }
        }
        if (refusal != null) {
            notes.add("question cancelled: " + refusal);
            questionService.cancel(stored.questionId(), refusal);
            if (out.questionText() != null && !out.questionText().isBlank()) {
                items.add(new TextItem(new ReplySegments.Segment(out.questionText(), 0), false));
            }
            return items;
        }
        items.add(new QuestionItem(stored.questionId(), stored.questionPublicId(), out.questionText(), options));
        return items;
    }

    /** The text parts joined into one message; stickers dropped, a question card kept after it. */
    static List<Item> oneParagraph(List<Item> items) {
        List<String> texts = new ArrayList<>();
        List<Item> rest = new ArrayList<>();
        for (Item item : items) {
            if (item instanceof TextItem text) {
                if (!text.segment().isSticker() && text.segment().text() != null && !text.segment().text().isBlank()) {
                    texts.add(text.segment().text().trim());
                }
            } else {
                rest.add(item);
            }
        }
        List<Item> joined = new ArrayList<>();
        if (!texts.isEmpty()) {
            joined.add(new TextItem(new ReplySegments.Segment(String.join(" ", texts), 0), false));
        }
        joined.addAll(rest);
        return joined;
    }

    /** The creator is alone in the room and has not chosen yet whether to go on alone or with the partner. */
    static boolean modeOpen(TurnMaterial m) {
        return m.room() != null && m.room().getSessionMode() == null && m.userIdOf("MEMBER") == null;
    }

    /** The financial companion: figures it heard go to the picture's form; a card comes after its words. */
    private void addFinanceCards(TurnMaterial m, DirectorDecision d, List<Item> items, List<String> notes) {
        if (!d.financeHints.isEmpty()) {
            financeService.hint(m.roomId(), d.financeHints);
            notes.add("finance: figures offered in the form " + d.financeHints.keySet());
        }
        if (!d.financeBudget.isEmpty() || !d.financeLimits.isEmpty()) {
            int written = financeService.heard(m.roomId(), d.financeBudget, d.financeLimits);
            notes.add("finance: " + written + " line(s) written in the budget book"
                    + (d.financeLimits.isEmpty() ? "" : ", limits " + d.financeLimits.keySet()));
        }
        if (d.financeCard == null) {
            return;
        }
        if (!"NONE".equals(d.safetyLevel)) {
            notes.add("finance: no card at safety level " + d.safetyLevel);
            return;
        }
        String label = switch (d.financeCard) {
            case "RISK" -> "آزمونک ریسک‌پذیری";
            case "PICTURE" -> "تصویر مالی شما";
            case "MARKET" -> "گزارش بازار";
            case "BUDGET" -> "دفتر بودجهٔ شما";
            default -> "سناریوهای پیشنهادی";
        };
        financeService.open(m.roomId(), d.financeCard, notes).ifPresent(card ->
                items.add(new CardItem(KitMarkers.content(card.getKind(), card.getPublicId(), label))));
    }

    /**
     * The teaching form: the teacher fits our lesson to this person into a card, kept for them and
     * shown only to them; the voice says in a line or two why it comes now and asks them to read it.
     * True when the turn is a lesson card (made, or made from the lesson's own words).
     */
    private boolean teachCard(TurnMaterial m, DirectorDecision d) {
        if (!"TEACH".equals(d.action) || !TeachKit.owns(d.lessonId) || teachCards == null
                || m.tags() == null || !m.tags().contains(TeachKit.TAG)) {
            return false;
        }
        Long userId = m.userIdOf(d.addressee);
        TeachCardTeacher.Fitted fitted = userId == null ? null : TeachCardTeacher.prepare(m, d, brain);
        if (fitted == null) {
            d.notes.add("teach: no card (no person or no lesson)");
            return false;
        }
        if (TeachCardTeacher.SAFETY.equals(fitted.note())) {
            // the teacher saw danger in the talk: no lesson now, a careful answer instead
            d.notes.add("teach: the teacher saw a safety concern; no card");
            d.action = "RESPOND";
            d.lessonId = null;
            d.briefDo = "Do not teach now. Answer the latest message carefully; if anything points to danger to the child "
                    + "or to someone at home, ask first whether they are safe right now.";
            d.briefLength = "SHORT";
            return true;
        }
        com.coupleai.coupleai.beinema.teach.TeachCard card = teachCards.save(m.roomId(), userId, d.lessonId,
                d.lessonReadiness, fitted);
        d.teachCardId = card.getPublicId();
        d.teachCardFor = userId;
        d.teachCardTitle = card.getTitle();
        d.notes.add(fitted.note());
        d.briefDo = "A lesson card «" + card.getTitle() + "» was just sent to " + m.nameOf(d.addressee)
                + "; only they see it. In one or two sentences say why it comes now, linked to what they do now ("
                + d.lessonTheirWay + "), and ask them to read it and answer its small question at the end.";
        d.briefMustNot.add("do not repeat the lesson's points; the card holds them");
        d.briefLength = "SHORT";
        return true;
    }

    /** A questionnaire card must be visible before the voice can refer to it as sent. */
    static List<Item> kitTestCardsFirst(List<Item> items) {
        List<Item> cards = items.stream().filter(item -> item instanceof CardItem card
                && (KitMarkers.TEST.equals(KitMarkers.kind(card.content()))
                || KitMarkers.ASSESSMENT.equals(KitMarkers.kind(card.content())))).toList();
        if (cards.isEmpty()) return List.of();
        List<Item> ordered = new ArrayList<>(cards);
        ordered.addAll(items.stream().filter(item -> !cards.contains(item)).toList());
        return ordered;
    }

    /** A lesson's card comes before her words about it; an assessment is delivered before its invitation. */
    private void addKitCards(TurnMaterial m, DirectorDecision d, List<Item> items, List<String> notes) {
        if (d.teachCardId != null) {
            items.add(new CardItem(KitMarkers.content(KitMarkers.TEACH, d.teachCardId, "درس: " + d.teachCardTitle),
                    d.teachCardFor));
            return;
        }
        if ("TEACH".equals(d.action) && d.lessonId != null) {
            ElikaKit.lesson(d.lessonId).ifPresent(lesson -> items.add(0, new CardItem(
                    KitMarkers.content(KitMarkers.LESSON, lesson.id(), "درس: " + lesson.faTitle()))));
        }
        if (d.kitTest == null || coupleTests == null) {
            return;
        }
        if (!"NONE".equals(d.safetyLevel)) {
            notes.add("kit: no test at safety level " + d.safetyLevel);
            return;
        }
        if ("DOSSIER".equals(d.kitTest)) {
            // the dossier of the completed tests, after her words about it
            if (coupleTests.hasDossier(m.roomId())) {
                items.add(new CardItem(KitMarkers.content(KitMarkers.MAP, "map-" + m.roomId(), "پروندهٔ آشنایی")));
            } else {
                notes.add("kit: no dossier before a test is complete");
            }
            return;
        }
        if (assessmentBank != null && assessmentBank.enabled()
                && assessmentBank.definitionForDecision(d.kitTest).isPresent()) {
            var definition = assessmentBank.definitionForDecision(d.kitTest).orElseThrow();
            var opened = assessmentBank.open(m.roomId(), definition.id());
            for (var assignment : opened) {
                items.add(new CardItem(KitMarkers.content(KitMarkers.ASSESSMENT, assignment.getPublicId(),
                        "پرسش‌نامهٔ اکتشافی: " + definition.title()), assignment.getUserId()));
            }
            if (opened.isEmpty()) notes.add("assessment: " + definition.id() + " already assigned");
            return;
        }
        ElikaKit.test(d.kitTest).ifPresentOrElse(test -> coupleTests.open(m.roomId(), test.key()).ifPresentOrElse(
                opened -> items.add(new CardItem(KitMarkers.content(KitMarkers.TEST, opened.getPublicId(), "پرسش‌نامهٔ اکتشافی: " + test.title()))),
                () -> notes.add("kit: " + test.key() + " was already given")),
                () -> notes.add("kit: unknown test " + d.kitTest));
    }

    private void deliver(Long roomId, Long agentId, Long triggerId, Item item) {
        if (item instanceof CardItem card) {
            if (card.visibleTo() != null) {
                chatRealtimeService.savePrivateAgentAndPublish(roomId, agentId, card.visibleTo(), card.content());
            } else {
                chatRealtimeService.saveAgentAndPublish(roomId, agentId, card.content());
            }
            return;
        }
        if (item instanceof TextItem text) {
            ReplySegments.Segment segment = text.segment();
            if (segment.isSticker()) {
                chatRealtimeService.saveStickerAndPublish(roomId, agentId, segment.stickerToken(), triggerId);
            } else {
                chatRealtimeService.saveAgentAndPublish(roomId, agentId, segment.text(), text.replyToTrigger() ? triggerId : null);
            }
            return;
        }
        QuestionItem question = (QuestionItem) item;
        List<ClarifyingQuestion> expired = questionService.open(question.questionId(), question.text(), question.options());
        Message message = chatRealtimeService.saveAgentAndPublish(roomId, agentId,
                QuestionMarkers.questionContent(question.publicId(), question.text()));
        if (message != null) {
            questionService.attachMessage(question.questionId(), message.getId());
        }
        for (ClarifyingQuestion old : expired) {
            eventHub.publishNamed(roomId, "question_updated", QuestionViews.view(old, null));
        }
    }

    private void publishQuestionChanges(TurnMaterial m, List<ClarifyingQuestion> changed) {
        for (ClarifyingQuestion question : changed) {
            QuestionResponse view = QuestionViews.view(question, m.nameOf(question.getParticipantRole()));
            if (view != null) {
                eventHub.publishNamed(m.roomId(), "question_updated", view);
            }
        }
    }

    private void expireStaleQuestions(Long roomId) {
        ChatRoom room = chatRoomRepository.findById(roomId).orElse(null);
        if (room == null) {
            return;
        }
        int session = room.getSessionNumber() == null ? 1 : room.getSessionNumber();
        for (ClarifyingQuestion question : questionService.expireStale(roomId, session)) {
            QuestionResponse view = QuestionViews.view(question, null);
            if (view != null) {
                eventHub.publishNamed(roomId, "question_updated", view);
            }
        }
    }

    private void applyGovernance(Long roomId, DirectorDecision d) {
        if ("NONE".equals(d.gov)) {
            return;
        }
        try {
            ChatRoom live = chatRoomRepository.findById(roomId).orElse(null);
            if (live != null) {
                participationPauseService.apply(live, new GovernanceDecision(
                        null,
                        GovernanceAction.fromToken(d.gov),
                        GovernanceTarget.fromToken(d.govTarget),
                        d.govDuration,
                        clip(d.rationale, 300),
                        "",
                        false
                ));
            }
        } catch (RuntimeException exception) {
            log.warn("Governance could not be applied in room {}: {}", roomId, exception.getMessage());
        }
    }

    private Long agentId(Long roomId) {
        return chatRoomAgentRepository.findActiveAgentIds(roomId).stream().findFirst().orElse(0L);
    }

    private static String clip(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
