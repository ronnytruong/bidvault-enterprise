package com.bidvault.aifraud.exception;

import com.bidvault.common.web.exception.ErrorDescriptor;

public enum AiFraudErrorCode implements ErrorDescriptor {

    DLQ_NOT_FOUND("AI_001", 404, "error.ai.dlq_not_found", "Dead-letter message not found"),
    DLQ_ALREADY_RESOLVED("AI_002", 409, "error.ai.dlq_already_resolved", "Dead-letter message has already been resolved"),
    SEARCH_UNAVAILABLE("AI_003", 503, "error.ai.search_unavailable", "Auction search index is temporarily unavailable");

    private final String code;
    private final int httpStatus;
    private final String messageKey;
    private final String defaultMessage;

    AiFraudErrorCode(String code, int httpStatus, String messageKey, String defaultMessage) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.messageKey = messageKey;
        this.defaultMessage = defaultMessage;
    }

    @Override
    public String code() {
        return code;
    }

    @Override
    public int httpStatus() {
        return httpStatus;
    }

    @Override
    public String messageKey() {
        return messageKey;
    }

    @Override
    public String defaultMessage() {
        return defaultMessage;
    }
}
