package com.coupleai.coupleai.beinema.Entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Private answers belong to one person. A room never owns or exposes the raw responses. */
@Entity
@Table(name = "assessment_assignments", indexes = {
        @Index(name = "idx_assessment_room", columnList = "chat_room_id"),
        @Index(name = "idx_assessment_owner", columnList = "user_id")
})
@Getter
@Setter
public class AssessmentAssignment extends BaseEntity {
    @Column(name = "public_id", nullable = false, unique = true, length = 36)
    private String publicId;
    @Column(name = "chat_room_id", nullable = false)
    private Long chatRoomId;
    @Column(name = "user_id", nullable = false)
    private Long userId;
    @Column(name = "assessment_id", nullable = false, length = 60)
    private String assessmentId;
    @Column(name = "definition_version", nullable = false, length = 40)
    private String definitionVersion;
    @Column(name = "scoring_version", nullable = false)
    private int scoringVersion;
    @Column(name = "definition_json", nullable = false, columnDefinition = "TEXT")
    private String definitionJson;
    @Column(name = "status", nullable = false, length = 20)
    private String status = "ASSIGNED";
    @Column(name = "responses_json", nullable = false, columnDefinition = "TEXT")
    private String responsesJson = "{}";
    @Column(name = "consent_at")
    private Instant consentAt;
    @Column(name = "consent_version")
    private Integer consentVersion;
    @Column(name = "completed_at")
    private Instant completedAt;
}
