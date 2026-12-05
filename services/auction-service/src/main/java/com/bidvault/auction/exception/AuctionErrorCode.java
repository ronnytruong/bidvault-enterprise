package com.bidvault.auction.exception;

import com.bidvault.common.web.exception.ErrorDescriptor;

public enum AuctionErrorCode implements ErrorDescriptor {

    AUCTION_NOT_FOUND("AUC_001", 404, "error.auction.not_found", "Auction not found"),
    NOT_AUCTION_SELLER("AUC_002", 403, "error.auction.not_seller", "Only the auction seller can perform this action"),
    INVALID_AUCTION_STATE("AUC_003", 409, "error.auction.invalid_state", "Auction state does not allow this operation"),
    SELLER_CANNOT_BID("AUC_004", 403, "error.auction.seller_cannot_bid", "Seller cannot bid on their own auction"),
    BID_TOO_LOW("AUC_005", 409, "error.auction.bid_too_low", "Bid amount is below minimum required bid"),
    MAX_BID_NOT_HIGHER("AUC_006", 409, "error.auction.max_bid_not_higher", "New maximum bid must be greater than current proxy maximum"),
    INSUFFICIENT_FUNDS("AUC_007", 400, "error.auction.insufficient_funds", "Insufficient available wallet balance for this bid"),
    AUCTION_LOCK_CONTENTION("AUC_008", 429, "error.auction.lock_contention", "Auction is experiencing high traffic, please retry"),
    WALLET_UNAVAILABLE("AUC_009", 503, "error.auction.wallet_unavailable", "Wallet service is temporarily unavailable, please retry"),
    OPTIMISTIC_CONFLICT("AUC_010", 409, "error.auction.optimistic_conflict", "Auction state changed concurrently, please retry"),
    INVALID_SCHEDULE("AUC_011", 400, "error.auction.invalid_schedule", "Auction schedule start and end times are invalid"),
    AUCTION_EXPIRED("AUC_012", 409, "error.auction.expired", "Auction has already ended"),
    INVALID_BID_AMOUNT("AUC_013", 400, "error.auction.invalid_bid_amount", "Bid amount must be greater than zero with at most 4 decimal places");

    private final String code;
    private final int httpStatus;
    private final String messageKey;
    private final String defaultMessage;

    AuctionErrorCode(String code, int httpStatus, String messageKey, String defaultMessage) {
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
