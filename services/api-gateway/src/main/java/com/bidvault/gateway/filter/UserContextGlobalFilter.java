package com.bidvault.gateway.filter;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.CommonErrorCode;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Optional;

@Component
public class UserContextGlobalFilter implements GlobalFilter, Ordered {

    private static final String PREFIX_BLOCKED_USER = "auth:blocked:";

    private final ReactiveStringRedisTemplate redisTemplate;

    public UserContextGlobalFilter(ReactiveStringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public int getOrder() {
        return -1;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest sanitized = exchange.getRequest().mutate()
                .headers(h -> {
                    h.remove(HeaderConstants.USER_ID);
                    h.remove(HeaderConstants.USER_ROLE);
                })
                .build();
        ServerWebExchange sanitizedExchange = exchange.mutate().request(sanitized).build();

        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .filter(JwtAuthenticationToken.class::isInstance)
                .cast(JwtAuthenticationToken.class)
                .map(auth -> Optional.of(auth.getToken()))
                .defaultIfEmpty(Optional.empty())
                .flatMap(optJwt -> optJwt.isEmpty()
                        ? chain.filter(sanitizedExchange)
                        : handleAuthenticated(sanitizedExchange, chain, optJwt.get()));
    }

    private Mono<Void> handleAuthenticated(ServerWebExchange exchange, GatewayFilterChain chain, Jwt jwt) {
        String userId = jwt.getSubject();
        String role = jwt.getClaimAsString("role");

        return redisTemplate.hasKey(PREFIX_BLOCKED_USER + userId)
                .defaultIfEmpty(false)
                .flatMap(blocked -> {
                    if (Boolean.TRUE.equals(blocked)) {
                        return Mono.error(new BidVaultException(CommonErrorCode.ACCOUNT_BLOCKED));
                    }
                    ServerHttpRequest mutated = exchange.getRequest().mutate()
                            .header(HeaderConstants.USER_ID, userId)
                            .header(HeaderConstants.USER_ROLE, role == null ? "" : role)
                            .build();
                    return chain.filter(exchange.mutate().request(mutated).build());
                });
    }
}
