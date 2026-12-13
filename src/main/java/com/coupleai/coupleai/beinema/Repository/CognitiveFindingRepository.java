package com.coupleai.coupleai.beinema.Repository;

import com.coupleai.coupleai.beinema.Entity.CognitiveFinding;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CognitiveFindingRepository extends JpaRepository<CognitiveFinding, Long> {
    List<CognitiveFinding> findAllByChatRoomIdOrderByIdAsc(Long roomId);
    List<CognitiveFinding> findAllBySourceMessageId(Long messageId);
    void deleteAllBySourceMessageId(Long messageId);
    void deleteAllByCreatedDecisionId(Long decisionId);
    void deleteAllByChatRoomId(Long roomId);
}
