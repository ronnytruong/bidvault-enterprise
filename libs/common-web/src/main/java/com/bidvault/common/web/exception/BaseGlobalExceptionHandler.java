package com.bidvault.common.web.exception;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.i18n.ErrorMessageResolver;
import com.bidvault.common.web.model.ApiErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;

import java.util.stream.Collectors;

/**
 * Shared Servlet MVC exception handler translating BidVaultException and validation errors with i18n.
 */
public abstract class BaseGlobalExceptionHandler {

    private final ErrorMessageResolver messageResolver;

    protected BaseGlobalExceptionHandler(ErrorMessageResolver messageResolver) {
        this.messageResolver = messageResolver;
    }

    @ExceptionHandler(BidVaultException.class)
    public ResponseEntity<ApiErrorResponse> handleBidVaultException(BidVaultException ex, HttpServletRequest request) {
        ErrorDescriptor descriptor = ex.getErrorDescriptor();
        return buildResponse(descriptor, request, ex.getArgs());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        String details = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return buildResponse(CommonErrorCode.VALIDATION_ERROR, request, details);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ApiErrorResponse> handleMissingHeader(MissingRequestHeaderException ex, HttpServletRequest request) {
        if (HeaderConstants.DEVICE_FINGERPRINT.equalsIgnoreCase(ex.getHeaderName())) {
            return buildResponse(CommonErrorCode.MISSING_DEVICE_FINGERPRINT, request);
        }
        return buildResponse(CommonErrorCode.VALIDATION_ERROR, request, ex.getHeaderName());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception ex, HttpServletRequest request) throws Exception {
        if (isSecurityException(ex)) {
            throw ex;
        }
        return buildResponse(CommonErrorCode.INTERNAL_ERROR, request);
    }

    private ResponseEntity<ApiErrorResponse> buildResponse(ErrorDescriptor descriptor, HttpServletRequest request, Object... args) {
        String message = messageResolver.resolve(descriptor, LocaleContextHolder.getLocale(), args);
        return ResponseEntity.status(descriptor.httpStatus()).body(ApiErrorResponse.of(
                descriptor.httpStatus(),
                descriptor.code(),
                message,
                request.getRequestURI(),
                request.getHeader(HeaderConstants.CORRELATION_ID)
        ));
    }

    private static boolean isSecurityException(Throwable ex) {
        for (Class<?> c = ex.getClass(); c != null; c = c.getSuperclass()) {
            String name = c.getName();
            if (name.startsWith("org.springframework.security.")) {
                return true;
            }
        }
        return false;
    }
}
