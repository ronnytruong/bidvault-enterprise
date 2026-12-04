package com.bidvault.common.web.exception;

/**
 * Base business/domain exception carrying a typed ErrorDescriptor and optional i18n message arguments.
 */
public class BidVaultException extends RuntimeException {

    private final ErrorDescriptor errorDescriptor;
    private final Object[] args;

    public BidVaultException(ErrorDescriptor errorDescriptor, Object... args) {
        super(errorDescriptor.defaultMessage());
        this.errorDescriptor = errorDescriptor;
        this.args = args == null ? new Object[0] : args;
    }

    public ErrorDescriptor getErrorDescriptor() {
        return errorDescriptor;
    }

    public Object[] getArgs() {
        return args;
    }
}
