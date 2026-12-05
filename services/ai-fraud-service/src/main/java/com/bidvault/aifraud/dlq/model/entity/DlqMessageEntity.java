package com.bidvault.aifraud.dlq.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dlq_messages")
@Getter
@Setter
@NoArgsConstructor
public class DlqMessageEntity {

    @Id
    private UUID id;

    @Column(name = "original_topic", nullable = false, length = 150)
    private String originalTopic;

    @Column(name = "dlt_topic", nullable = false, length = 150)
    private String dltTopic;

    @Column(name = "partition_id", nullable = false)
    private int partitionId;

    @Column(name = "offset_id", nullable = false)
    private long offsetId;

    @Column(name = "message_key", length = 150)
    private String messageKey;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String payload;

    @Column(name = "exception_message", columnDefinition = "TEXT")
    private String exceptionMessage;

    @Column(name = "stack_trace", columnDefinition = "TEXT")
    private String stackTrace;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DlqMessageStatus status = DlqMessageStatus.PENDING;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @PrePersist
    void prePersist() {
        if (id == null) {
            id = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
