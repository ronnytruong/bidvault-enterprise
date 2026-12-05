package com.bidvault.wallet.grpc;

import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.ErrorDescriptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.server.advice.GrpcAdvice;
import net.devh.boot.grpc.server.advice.GrpcExceptionHandler;

@Slf4j
@GrpcAdvice
public class GrpcExceptionAdvice {

    @GrpcExceptionHandler(BidVaultException.class)
    public StatusRuntimeException handleBidVaultException(BidVaultException ex) {
        ErrorDescriptor descriptor = ex.getErrorDescriptor();
        Status status = switch (descriptor.httpStatus()) {
            case 400 -> Status.INVALID_ARGUMENT;
            case 401 -> Status.UNAUTHENTICATED;
            case 403 -> Status.PERMISSION_DENIED;
            case 404 -> Status.NOT_FOUND;
            case 409 -> Status.FAILED_PRECONDITION;
            default -> Status.INTERNAL;
        };
        return status.withDescription("[%s] %s".formatted(descriptor.code(), ex.getMessage()))
                .asRuntimeException();
    }

    @GrpcExceptionHandler(Exception.class)
    public StatusRuntimeException handleUnexpectedException(Exception ex) {
        log.error("Unhandled gRPC exception in wallet-service", ex);
        return Status.INTERNAL.withDescription("Internal wallet service error")
                .asRuntimeException();
    }
}
