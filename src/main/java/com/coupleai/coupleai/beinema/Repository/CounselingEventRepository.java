package com.coupleai.coupleai.beinema.Repository;

import com.coupleai.coupleai.beinema.Entity.CounselingEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface CounselingEventRepository extends JpaRepository<CounselingEvent, Long> {
    Optional<CounselingEvent> findByChatRoomIdAndEventKey(Long roomId, String eventKey);

    List<CounselingEvent> findByChatRoomIdAndProcessedAtIsNullOrderByIdAsc(Long roomId);

    @Query("select distinct event.chatRoomId from CounselingEvent event where event.processedAt is null")
    List<Long> findPendingRoomIds();

    void deleteAllByChatRoomId(Long roomId);
}
