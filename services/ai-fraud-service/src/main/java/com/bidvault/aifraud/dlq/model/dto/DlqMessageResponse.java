package com.bidvault.aifraud.dlq.model.dto;

import com.bidvault.aifraud.dlq.model.entity.DlqMessageStatus;

import java.time.Instant;
import java.util.UUID;

public record DlqMessageResponse(
        UUID id,
        String originalTopic,
        String dltTopic,
        int partitionId,
        long offsetId,
        String messageKey,
        String payload,
        String exceptionMessage,
        DlqMessageStatus status,
        Instant createdAt,
        Instant resolvedAt
) {
}
