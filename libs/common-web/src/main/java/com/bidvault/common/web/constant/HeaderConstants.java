package com.bidvault.common.web.constant;

/**
 * Canonical HTTP header names propagated across API Gateway and downstream services.
 */
public final class HeaderConstants {

    private HeaderConstants() {
    }

    public static final String CORRELATION_ID = "X-Correlation-Id";
    public static final String USER_ID = "X-User-Id";
    public static final String USER_ROLE = "X-User-Role";
    public static final String DEVICE_FINGERPRINT = "X-Device-Fingerprint";
    public static final String FORWARDED_FOR = "X-Forwarded-For";
    public static final String IDEMPOTENCY_KEY = "Idempotency-Key";
}
