package com.coupleai.coupleai.beinema.Repository;

import com.coupleai.coupleai.beinema.Entity.AssessmentAssignment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AssessmentAssignmentRepository extends JpaRepository<AssessmentAssignment, Long> {
    List<AssessmentAssignment> findAllByChatRoomIdOrderByIdDesc(Long chatRoomId);
    List<AssessmentAssignment> findAllByUserIdOrderByIdDesc(Long userId);
    List<AssessmentAssignment> findAllByChatRoomIdAndAssessmentIdOrderByIdDesc(Long chatRoomId, String assessmentId);
    Optional<AssessmentAssignment> findByPublicId(String publicId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AssessmentAssignment a where a.publicId = :publicId")
    Optional<AssessmentAssignment> findByPublicIdForUpdate(@Param("publicId") String publicId);

    void deleteAllByChatRoomId(Long chatRoomId);
    void deleteAllByUserId(Long userId);
}
