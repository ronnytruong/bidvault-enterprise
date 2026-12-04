package com.bidvault.common.web.exception;

/**
 * Cross-cutting platform error codes shared across Gateway and microservices.
 */
public enum CommonErrorCode implements ErrorDescriptor {

    VALIDATION_ERROR("SYS_001", 400, "error.sys.validation", "Validation failed: {0}"),
    INTERNAL_ERROR("SYS_002", 500, "error.sys.internal", "Internal server error"),
    UNAUTHORIZED("SYS_003", 401, "error.sys.unauthorized", "Authentication required"),
    FORBIDDEN("SYS_004", 403, "error.sys.forbidden", "Access denied"),
    RATE_LIMIT_EXCEEDED("SYS_005", 429, "error.sys.rate_limit", "Too many requests"),
    MISSING_DEVICE_FINGERPRINT("AUTH_001", 400, "error.auth.missing_fingerprint", "Header X-Device-Fingerprint is required (1-128 chars)"),
    ACCOUNT_BLOCKED("AUTH_007", 403, "error.auth.account_blocked", "Account access has been revoked");

    private final String code;
    private final int httpStatus;
    private final String messageKey;
    private final String defaultMessage;

    CommonErrorCode(String code, int httpStatus, String messageKey, String defaultMessage) {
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
