package com.bidvault.identity.exception;

import com.bidvault.common.web.exception.ErrorDescriptor;

public enum IdentityErrorCode implements ErrorDescriptor {

    ADMIN_REGISTRATION_FORBIDDEN("AUTH_002", 403, "error.auth.admin_registration_forbidden", "Cannot self-register ADMIN role"),
    EMAIL_ALREADY_EXISTS("AUTH_003", 409, "error.auth.email_exists", "Email is already registered"),
    INVALID_CREDENTIALS("AUTH_004", 401, "error.auth.invalid_credentials", "Invalid email or password"),
    ACCOUNT_LOCKED("AUTH_005", 403, "error.auth.account_locked", "Account is locked"),
    ACCOUNT_BANNED("AUTH_006", 403, "error.auth.account_banned", "Account is banned"),
    INVALID_REFRESH_TOKEN("AUTH_008", 401, "error.auth.invalid_refresh_token", "Refresh token is invalid or expired"),
    REFRESH_TOKEN_REUSED("AUTH_009", 401, "error.auth.refresh_token_reused", "Refresh token reuse detected; session revoked"),
    DEVICE_MISMATCH("AUTH_010", 401, "error.auth.device_mismatch", "Device fingerprint mismatch"),
    USER_NOT_FOUND("AUTH_011", 404, "error.auth.user_not_found", "User not found");

    private final String code;
    private final int httpStatus;
    private final String messageKey;
    private final String defaultMessage;

    IdentityErrorCode(String code, int httpStatus, String messageKey, String defaultMessage) {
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
