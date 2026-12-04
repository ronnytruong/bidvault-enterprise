package com.bidvault.gateway;

import com.bidvault.common.web.HeaderConstants;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class ApiGatewayIntegrationTest {

    @Container
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    private static HttpServer mockBackend;
    private static RSAKey rsaKey;
    private static int backendPort;

    @BeforeAll
    static void startMockServices() throws Exception {
        rsaKey = new RSAKeyGenerator(2048)
                .keyID("gw-test-key")
                .keyUse(KeyUse.SIGNATURE)
                .algorithm(JWSAlgorithm.RS256)
                .generate();
        String jwksJson = new JWKSet(rsaKey.toPublicJWK()).toString();

        mockBackend = HttpServer.create(new InetSocketAddress(0), 0);
        backendPort = mockBackend.getAddress().getPort();

        mockBackend.createContext("/.well-known/jwks.json", ex -> {
            byte[] resp = jwksJson.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, resp.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(resp);
            }
        });

        mockBackend.createContext("/api/v1/auctions", ex -> {
            String xUserId = ex.getRequestHeaders().getFirst(HeaderConstants.USER_ID);
            String xUserRole = ex.getRequestHeaders().getFirst(HeaderConstants.USER_ROLE);
            String cid = ex.getRequestHeaders().getFirst(HeaderConstants.CORRELATION_ID);
            String payload = String.format("{\"userId\":\"%s\",\"role\":\"%s\",\"cid\":\"%s\"}",
                    xUserId == null ? "" : xUserId,
                    xUserRole == null ? "" : xUserRole,
                    cid == null ? "" : cid);
            byte[] resp = payload.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, resp.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(resp);
            }
        });

        mockBackend.start();
    }

    @AfterAll
    static void stopMockServices() {
        if (mockBackend != null) {
            mockBackend.stop(0);
        }
    }

    @DynamicPropertySource
    static void overrideProperties(DynamicPropertyRegistry registry) {
        String baseUrl = "http://localhost:" + backendPort;
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", () -> baseUrl + "/.well-known/jwks.json");
        registry.add("bidvault.routes.identity-uri", () -> baseUrl);
        registry.add("bidvault.routes.auction-uri", () -> baseUrl);
        registry.add("bidvault.routes.wallet-uri", () -> baseUrl);
        registry.add("bidvault.routes.ai-fraud-uri", () -> baseUrl);
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ReactiveStringRedisTemplate redisTemplate;

    @Test
    void enforcesAuthFingerprintAntiSpoofingAndRateLimiting() throws Exception {
        // 1. /api/v1/time works directly on Gateway
        webTestClient.get().uri("/api/v1/time")
                .exchange()
                .expectStatus().isOk()
                .expectBody(Map.class)
                .value(body -> assertThat(body).containsKey("serverTimeMs"));

        // 2. Unauthenticated POST bid -> 401
        webTestClient.post().uri("/api/v1/auctions/a1/bids")
                .header(HeaderConstants.DEVICE_FINGERPRINT, "fp-1")
                .exchange()
                .expectStatus().isUnauthorized();

        String userId = UUID.randomUUID().toString();
        String jwt = issueSignedJwt(userId, "BIDDER");

        // 3. Authenticated POST bid missing X-Device-Fingerprint -> 400
        webTestClient.post().uri("/api/v1/auctions/a1/bids")
                .headers(h -> h.setBearerAuth(jwt))
                .exchange()
                .expectStatus().isBadRequest();

        // 4. Spoofed X-User-Id / X-User-Role are stripped and replaced with JWT claims
        webTestClient.post().uri("/api/v1/auctions/a1/bids")
                .headers(h -> {
                    h.setBearerAuth(jwt);
                    h.set(HeaderConstants.DEVICE_FINGERPRINT, "fp-valid");
                    h.set(HeaderConstants.USER_ID, "attacker-spoof");
                    h.set(HeaderConstants.USER_ROLE, "ADMIN");
                })
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.userId").isEqualTo(userId)
                .jsonPath("$.role").isEqualTo("BIDDER");

        // 5. Bursting > 10 requests to /bids triggers 429 Too Many Requests
        boolean hit429 = false;
        for (int i = 0; i < 15; i++) {
            HttpStatus status = HttpStatus.resolve(webTestClient.post().uri("/api/v1/auctions/a1/bids")
                    .headers(h -> {
                        h.setBearerAuth(jwt);
                        h.set(HeaderConstants.DEVICE_FINGERPRINT, "fp-valid");
                    })
                    .exchange()
                    .returnResult(String.class)
                    .getStatus()
                    .value());
            if (status == HttpStatus.TOO_MANY_REQUESTS) {
                hit429 = true;
                break;
            }
        }
        assertThat(hit429).isTrue();

        // 6. Blocked user in Redis -> 403 Forbidden (independent of /bids rate-limiter bucket)
        String blockedUserId = UUID.randomUUID().toString();
        String blockedJwt = issueSignedJwt(blockedUserId, "BIDDER");
        redisTemplate.opsForValue().set("auth:blocked:" + blockedUserId, "1").block();
        webTestClient.get().uri("/api/v1/wallets/me")
                .headers(h -> h.setBearerAuth(blockedJwt))
                .exchange()
                .expectStatus().isForbidden();
    }

    private static String issueSignedJwt(String userId, String role) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(userId)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(300)))
                .claim("role", role)
                .build();
        SignedJWT signed = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(rsaKey.getKeyID()).build(),
                claims
        );
        signed.sign(new RSASSASigner(rsaKey.toPrivateKey()));
        return signed.serialize();
    }
}
