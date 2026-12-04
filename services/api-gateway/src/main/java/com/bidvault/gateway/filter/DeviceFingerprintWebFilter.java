package com.bidvault.gateway.filter;

import com.bidvault.common.web.ApiErrorResponse;
import com.bidvault.common.web.HeaderConstants;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Set;

@Component
public class DeviceFingerprintWebFilter implements WebFilter, Ordered {

    private static final Set<HttpMethod> MUTATING_METHODS = Set.of(
            HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE
    );

    private final ObjectMapper objectMapper;

    public DeviceFingerprintWebFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public int getOrder() {
        return 0;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (!requiresDeviceFingerprint(exchange)) {
            return chain.filter(exchange);
        }

        String fp = exchange.getRequest().getHeaders().getFirst(HeaderConstants.DEVICE_FINGERPRINT);
        if (fp == null || fp.isBlank() || fp.length() > 128) {
            return writeBadRequest(exchange);
        }

        return chain.filter(exchange);
    }

    private static boolean requiresDeviceFingerprint(ServerWebExchange exchange) {
        HttpMethod method = exchange.getRequest().getMethod();
        String path = exchange.getRequest().getURI().getPath();
        if (method == null || !MUTATING_METHODS.contains(method)) {
            return false;
        }
        if (path.equals("/api/v1/auth/register")
                || path.equals("/api/v1/auth/login")
                || path.equals("/api/v1/auth/refresh")) {
            return true;
        }
        return path.startsWith("/api/v1/auctions") || path.startsWith("/api/v1/wallets");
    }

    private Mono<Void> writeBadRequest(ServerWebExchange exchange) {
        exchange.getResponse().setStatusCode(HttpStatus.BAD_REQUEST);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        ApiErrorResponse error = ApiErrorResponse.of(
                HttpStatus.BAD_REQUEST.value(),
                "MISSING_DEVICE_FINGERPRINT",
                "Header X-Device-Fingerprint is required (1-128 chars)",
                exchange.getRequest().getURI().getPath(),
                exchange.getRequest().getHeaders().getFirst(HeaderConstants.CORRELATION_ID)
        );
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(error);
        } catch (JsonProcessingException e) {
            body = "{\"status\":400,\"errorCode\":\"MISSING_DEVICE_FINGERPRINT\"}".getBytes(StandardCharsets.UTF_8);
        }
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(body);
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }
}
