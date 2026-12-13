package com.coupleai.coupleai.beinema.counseling;

import com.coupleai.coupleai.beinema.Entity.User;
import com.coupleai.coupleai.beinema.Exception.ChatRoomAccessDeniedException;
import com.coupleai.coupleai.beinema.Repository.ChatRoomParticipantRepository;
import com.coupleai.coupleai.beinema.Repository.ChatRoomRepository;
import com.coupleai.coupleai.beinema.Repository.CognitiveFindingRepository;
import com.coupleai.coupleai.beinema.Repository.MessageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A member's authorized view. The model's hypotheses are visibly provisional. */
@Service
@RequiredArgsConstructor
public class CognitiveProfileService {
    private final ChatRoomRepository rooms;
    private final ChatRoomParticipantRepository participants;
    private final CognitiveFindingRepository findings;
    private final MessageRepository messages;

    @Transactional(readOnly = true)
    public Map<String, Object> view(Long roomId, User viewer) {
        var room = rooms.findById(roomId).orElseThrow(() -> new ChatRoomAccessDeniedException("Access denied"));
        var member = participants.findByChatRoomAndUser(room, viewer)
                .filter(p -> p.isActiveMember())
                .orElseThrow(() -> new ChatRoomAccessDeniedException("Access denied"));
        Integer visibleFrom = member.getVisibleFromSequence();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var finding : findings.findAllByChatRoomIdOrderByIdAsc(roomId)) {
            if ("PRIVATE".equals(finding.getVisibility())
                    && !viewer.getId().equals(finding.getParticipantUserId())) continue;
            if (!"PRIVATE".equals(finding.getVisibility()) && !"SHARED".equals(finding.getVisibility())) continue;
            var source = messages.findById(finding.getSourceMessageId()).orElse(null);
            if (source == null || Boolean.TRUE.equals(source.getDeleted()) || source.getChatRoom() == null
                    || !roomId.equals(source.getChatRoom().getId())) continue;
            if (visibleFrom != null && (source.getSequenceNumber() == null
                    || source.getSequenceNumber() < visibleFrom)) continue;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", finding.getId());
            row.put("domain", finding.getDomain());
            row.put("kind", finding.getKind());
            row.put("statement", finding.getStatement());
            row.put("sourceMessageId", finding.getSourceMessageId());
            row.put("reviewStatus", finding.getReviewStatus());
            row.put("scope", "PRIVATE".equals(finding.getVisibility()) ? "MINE" : "SHARED");
            row.put("createdAt", finding.getCreatedAt());
            rows.add(row);
        }
        return Map.of("roomId", roomId, "findings", rows);
    }
}
