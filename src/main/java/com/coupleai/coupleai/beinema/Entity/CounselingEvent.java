package com.coupleai.coupleai.beinema.Entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

/** A durable event awaiting the next counselor turn. No participant text is used as an idempotency key. */
@Entity
@Table(name = "counseling_events",
        uniqueConstraints = @UniqueConstraint(name = "uq_counseling_event_key", columnNames = {"chat_room_id", "event_key"}),
        indexes = @Index(name = "idx_counseling_event_pending", columnList = "chat_room_id,processed_at"))
@Getter
@Setter
public class CounselingEvent extends BaseEntity {
    @Column(name = "chat_room_id", nullable = false)
    private Long chatRoomId;

    @Column(name = "event_key", nullable = false, length = 180)
    private String eventKey;

    @Column(name = "message_id")
    private Long messageId;

    @Column(name = "note", nullable = false, columnDefinition = "TEXT")
    private String note;

    @Column(name = "processed_at")
    private java.time.LocalDateTime processedAt;
}
