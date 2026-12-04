package com.bidvault.identity.exception;

import com.bidvault.common.web.exception.BaseGlobalExceptionHandler;
import com.bidvault.common.web.i18n.ErrorMessageResolver;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler extends BaseGlobalExceptionHandler {

    public GlobalExceptionHandler(ErrorMessageResolver messageResolver) {
        super(messageResolver);
    }
}
