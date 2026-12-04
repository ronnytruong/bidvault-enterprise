package com.bidvault.gateway.filter;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.CommonErrorCode;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.util.Set;

@Component
public class DeviceFingerprintWebFilter implements WebFilter, Ordered {

    private static final Set<HttpMethod> MUTATING_METHODS = Set.of(
            HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE
    );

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
            return Mono.error(new BidVaultException(CommonErrorCode.MISSING_DEVICE_FINGERPRINT));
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
}
