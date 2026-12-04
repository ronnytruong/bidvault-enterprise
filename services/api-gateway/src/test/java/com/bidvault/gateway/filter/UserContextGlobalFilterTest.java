package com.bidvault.gateway.filter;

import com.bidvault.common.web.HeaderConstants;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserContextGlobalFilterTest {

    @Mock
    private ReactiveStringRedisTemplate redisTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void stripsSpoofedHeadersAndInjectsVerifiedJwtIdentity() {
        UserContextGlobalFilter filter = new UserContextGlobalFilter(redisTemplate, objectMapper);
        when(redisTemplate.hasKey("auth:blocked:real-user-id")).thenReturn(Mono.just(false));

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .subject("real-user-id")
                .claim("role", "BIDDER")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        JwtAuthenticationToken auth = new JwtAuthenticationToken(jwt);

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/auctions/1/bids")
                        .header(HeaderConstants.USER_ID, "spoofed-admin-id")
                        .header(HeaderConstants.USER_ROLE, "ADMIN")
                        .build()
        );

        AtomicReference<String> forwardedUser = new AtomicReference<>();
        AtomicReference<String> forwardedRole = new AtomicReference<>();
        AtomicInteger chainCalls = new AtomicInteger(0);
        GatewayFilterChain chain = ex -> {
            chainCalls.incrementAndGet();
            forwardedUser.set(ex.getRequest().getHeaders().getFirst(HeaderConstants.USER_ID));
            forwardedRole.set(ex.getRequest().getHeaders().getFirst(HeaderConstants.USER_ROLE));
            return Mono.empty();
        };

        StepVerifier.create(filter.filter(exchange, chain)
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(auth)))
                .verifyComplete();

        assertThat(chainCalls.get()).isEqualTo(1);
        assertThat(forwardedUser.get()).isEqualTo("real-user-id");
        assertThat(forwardedRole.get()).isEqualTo("BIDDER");
    }

    @Test
    void rejectsBlockedUserFromRedisWithForbidden() {
        UserContextGlobalFilter filter = new UserContextGlobalFilter(redisTemplate, objectMapper);
        when(redisTemplate.hasKey("auth:blocked:banned-user")).thenReturn(Mono.just(true));

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "RS256")
                .subject("banned-user")
                .claim("role", "BIDDER")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .build();
        JwtAuthenticationToken auth = new JwtAuthenticationToken(jwt);

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.post("/api/v1/auctions/1/bids").build()
        );
        GatewayFilterChain chain = ex -> Mono.empty();

        StepVerifier.create(filter.filter(exchange, chain)
                        .contextWrite(ReactiveSecurityContextHolder.withAuthentication(auth)))
                .verifyComplete();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void stripsSpoofedHeadersOnAnonymousPublicRequests() {
        UserContextGlobalFilter filter = new UserContextGlobalFilter(redisTemplate, objectMapper);

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/auctions/1")
                        .header(HeaderConstants.USER_ID, "spoofed-id")
                        .header(HeaderConstants.USER_ROLE, "ADMIN")
                        .build()
        );

        AtomicReference<String> forwardedUser = new AtomicReference<>("initial");
        AtomicReference<String> forwardedRole = new AtomicReference<>("initial");
        GatewayFilterChain chain = ex -> {
            forwardedUser.set(ex.getRequest().getHeaders().getFirst(HeaderConstants.USER_ID));
            forwardedRole.set(ex.getRequest().getHeaders().getFirst(HeaderConstants.USER_ROLE));
            return Mono.empty();
        };

        StepVerifier.create(filter.filter(exchange, chain)).verifyComplete();

        assertThat(forwardedUser.get()).isNull();
        assertThat(forwardedRole.get()).isNull();
    }
}
