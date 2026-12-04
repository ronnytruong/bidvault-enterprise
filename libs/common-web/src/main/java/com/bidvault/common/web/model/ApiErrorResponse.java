package com.bidvault.common.web.model;

import java.time.Instant;

/**
 * Standard REST error payload returned across BidVault services.
 */
public record ApiErrorResponse(
        Instant timestamp,
        int status,
        String errorCode,
        String message,
        String path,
        String correlationId
) {
    public static ApiErrorResponse of(int status, String errorCode, String message, String path, String correlationId) {
        return new ApiErrorResponse(Instant.now(), status, errorCode, message, path, correlationId);
    }
}
