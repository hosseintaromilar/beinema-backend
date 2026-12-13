package com.coupleai.coupleai.beinema.Entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** A sourced, provisional observation for one person or the shared relationship. */
@Entity
@Table(name = "cognitive_findings", indexes = {
        @Index(name = "idx_cognitive_room", columnList = "chat_room_id"),
        @Index(name = "idx_cognitive_source", columnList = "source_message_id")
})
@Getter
@Setter
public class CognitiveFinding extends BaseEntity {
    @Column(name = "chat_room_id", nullable = false)
    private Long chatRoomId;

    @Column(name = "participant_user_id")
    private Long participantUserId;

    @Column(name = "domain", nullable = false, length = 32)
    private String domain;

    @Column(name = "kind", nullable = false, length = 20)
    private String kind;

    @Column(name = "statement", nullable = false, length = 500)
    private String statement;

    @Column(name = "source_message_id", nullable = false)
    private Long sourceMessageId;

    @Column(name = "created_decision_id", nullable = false)
    private Long createdDecisionId;

    @Column(name = "visibility", nullable = false, length = 8)
    private String visibility;

    @Column(name = "review_status", nullable = false, length = 16)
    private String reviewStatus;
}
