package com.bidvault.auction.exception;

import com.bidvault.common.web.exception.BaseGlobalExceptionHandler;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.i18n.ErrorMessageResolver;
import com.bidvault.common.web.model.ApiErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler extends BaseGlobalExceptionHandler {

    public GlobalExceptionHandler(ErrorMessageResolver messageResolver) {
        super(messageResolver);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ApiErrorResponse> handleOptimisticLock(
            OptimisticLockingFailureException ex,
            HttpServletRequest request
    ) {
        return handleBidVaultException(new BidVaultException(AuctionErrorCode.OPTIMISTIC_CONFLICT), request);
    }
}
