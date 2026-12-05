package com.bidvault.wallet.exception;

import com.bidvault.common.web.exception.ErrorDescriptor;

public enum WalletErrorCode implements ErrorDescriptor {

    INVALID_AMOUNT("WAL_001", 400, "error.wallet.invalid_amount", "Amount must be greater than zero with at most 4 decimal places"),
    INSUFFICIENT_FUNDS("WAL_002", 400, "error.wallet.insufficient_funds", "Insufficient available wallet balance"),
    WALLET_NOT_FOUND("WAL_003", 404, "error.wallet.not_found", "Wallet not found"),
    HOLD_NOT_FOUND("WAL_004", 404, "error.wallet.hold_not_found", "Active escrow hold not found for auction"),
    HOLD_ALREADY_CAPTURED("WAL_005", 409, "error.wallet.hold_already_captured", "Escrow hold has already been captured"),
    INVALID_TARGET_HOLD("WAL_006", 400, "error.wallet.invalid_target_hold", "Target hold amount cannot be lower than current held amount"),
    INSUFFICIENT_ESCROW("WAL_007", 409, "error.wallet.insufficient_escrow", "Insufficient platform escrow balance for payout"),
    RECONCILIATION_FAILED("WAL_008", 500, "error.wallet.reconciliation_failed", "Financial reconciliation invariants violated");

    private final String code;
    private final int httpStatus;
    private final String messageKey;
    private final String defaultMessage;

    WalletErrorCode(String code, int httpStatus, String messageKey, String defaultMessage) {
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
