package com.bidvault.gateway.exception;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.CommonErrorCode;
import com.bidvault.common.web.exception.ErrorDescriptor;
import com.bidvault.common.web.i18n.ErrorMessageResolver;
import com.bidvault.common.web.model.ApiErrorResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.web.reactive.error.ErrorWebExceptionHandler;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Unified Reactive exception handler for API Gateway filters and Spring Security rejections.
 */
@Component
@Order(-2)
public class GatewayExceptionHandler implements ErrorWebExceptionHandler {

    private final ErrorMessageResolver messageResolver;
    private final ObjectMapper objectMapper;

    public GatewayExceptionHandler(ErrorMessageResolver messageResolver, ObjectMapper objectMapper) {
        this.messageResolver = messageResolver;
        this.objectMapper = objectMapper;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable ex) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(ex);
        }

        if (ex instanceof BidVaultException bve) {
            return writeError(exchange, bve.getErrorDescriptor(), bve.getArgs());
        }
        if (ex instanceof ResponseStatusException rse) {
            int status = rse.getStatusCode().value();
            String code = status == HttpStatus.NOT_FOUND.value() ? "SYS_404" : "SYS_" + status;
            String msg = rse.getReason() != null ? rse.getReason() : rse.getMessage();
            return writeRawError(exchange, status, code, msg);
        }
        return writeError(exchange, CommonErrorCode.INTERNAL_ERROR);
    }

    public Mono<Void> writeError(ServerWebExchange exchange, ErrorDescriptor descriptor, Object... args) {
        Locale locale = resolveLocale(exchange);
        String message = messageResolver.resolve(descriptor, locale, args);
        return writeRawError(exchange, descriptor.httpStatus(), descriptor.code(), message);
    }

    private Mono<Void> writeRawError(ServerWebExchange exchange, int status, String code, String message) {
        exchange.getResponse().setStatusCode(HttpStatus.valueOf(status));
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);

        ApiErrorResponse error = ApiErrorResponse.of(
                status,
                code,
                message,
                exchange.getRequest().getURI().getPath(),
                exchange.getRequest().getHeaders().getFirst(HeaderConstants.CORRELATION_ID)
        );
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(error);
        } catch (JsonProcessingException e) {
            body = String.format("{\"status\":%d,\"errorCode\":\"%s\"}", status, code).getBytes(StandardCharsets.UTF_8);
        }
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(body);
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }

    private static Locale resolveLocale(ServerWebExchange exchange) {
        List<Locale> locales = exchange.getRequest().getHeaders().getAcceptLanguageAsLocales();
        return locales.isEmpty() ? Locale.ENGLISH : locales.getFirst();
    }
}
