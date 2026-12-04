package com.bidvault.common.web.exception;

/**
 * Contract for domain-specific error code enums across BidVault services.
 */
public interface ErrorDescriptor {

    String code();

    int httpStatus();

    String messageKey();

    String defaultMessage();
}
