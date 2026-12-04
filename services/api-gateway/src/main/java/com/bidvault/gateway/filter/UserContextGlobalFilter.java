package com.bidvault.gateway.filter;

import com.bidvault.common.web.ApiErrorResponse;
import com.bidvault.common.web.HeaderConstants;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

@Component
public class UserContextGlobalFilter implements GlobalFilter, Ordered {

    private static final String PREFIX_BLOCKED_USER = "auth:blocked:";

    private final ReactiveStringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public UserContextGlobalFilter(ReactiveStringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public int getOrder() {
        return -1;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        // Strip spoofed identity headers before evaluating authentication.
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
                        return writeForbidden(exchange);
                    }
                    ServerHttpRequest mutated = exchange.getRequest().mutate()
                            .header(HeaderConstants.USER_ID, userId)
                            .header(HeaderConstants.USER_ROLE, role == null ? "" : role)
                            .build();
                    return chain.filter(exchange.mutate().request(mutated).build());
                });
    }

    private Mono<Void> writeForbidden(ServerWebExchange exchange) {
        exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
        ApiErrorResponse error = ApiErrorResponse.of(
                HttpStatus.FORBIDDEN.value(),
                "ACCOUNT_BLOCKED",
                "Account access has been revoked",
                exchange.getRequest().getURI().getPath(),
                exchange.getRequest().getHeaders().getFirst(HeaderConstants.CORRELATION_ID)
        );
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(error);
        } catch (JsonProcessingException e) {
            body = "{\"status\":403,\"errorCode\":\"ACCOUNT_BLOCKED\"}".getBytes(StandardCharsets.UTF_8);
        }
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(body);
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }
}
