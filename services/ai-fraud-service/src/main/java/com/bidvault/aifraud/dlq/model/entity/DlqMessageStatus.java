package com.bidvault.aifraud.dlq.model.entity;

public enum DlqMessageStatus {
    PENDING,
    REPLAYED,
    COMPENSATED,
    IGNORED
}
