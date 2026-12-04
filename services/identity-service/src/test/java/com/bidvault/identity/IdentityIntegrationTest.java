package com.bidvault.identity;

import com.bidvault.common.web.HeaderConstants;
import com.bidvault.common.web.UserRole;
import com.bidvault.identity.domain.UserEntity;
import com.bidvault.identity.domain.UserRepository;
import com.bidvault.identity.domain.UserStatus;
import com.bidvault.identity.service.JwtKeyService;
import com.bidvault.identity.web.AuthDtos.AuthTokenResponse;
import com.bidvault.identity.web.AuthDtos.LoginRequest;
import com.bidvault.identity.web.AuthDtos.RefreshRequest;
import com.bidvault.identity.web.AuthDtos.RegisterRequest;
import com.bidvault.identity.web.AuthDtos.UpdateUserStatusRequest;
import com.bidvault.identity.web.AuthDtos.UserProfileResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers(disabledWithoutDocker = true)
class IdentityIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtKeyService jwtKeyService;

    @Test
    void fullAuthLifecycleAndTokenRotationAndAdminLock() {
        HttpHeaders fpHeaders = new HttpHeaders();
        fpHeaders.set(HeaderConstants.DEVICE_FINGERPRINT, "device-fp-abc");

        // 1. Missing fingerprint -> 400
        ResponseEntity<String> missingFp = restTemplate.postForEntity(
                "/api/v1/auth/register",
                new RegisterRequest("nofp@bidvault.io", "Password123!", "No FP", UserRole.BIDDER),
                String.class
        );
        assertThat(missingFp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // 2. Register bidder -> 201
        ResponseEntity<UserProfileResponse> reg = restTemplate.postForEntity(
                "/api/v1/auth/register",
                new HttpEntity<>(new RegisterRequest("alice@bidvault.io", "Password123!", "Alice", UserRole.BIDDER), fpHeaders),
                UserProfileResponse.class
        );
        assertThat(reg.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(reg.getBody()).isNotNull();

        // 3. Login -> 200 + JWT + Refresh Token
        ResponseEntity<AuthTokenResponse> login = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new HttpEntity<>(new LoginRequest("alice@bidvault.io", "Password123!"), fpHeaders),
                AuthTokenResponse.class
        );
        assertThat(login.getStatusCode()).isEqualTo(HttpStatus.OK);
        AuthTokenResponse tokens = login.getBody();
        assertThat(tokens).isNotNull();

        // 4. JWKS exposed
        @SuppressWarnings("unchecked")
        Map<String, Object> jwks = restTemplate.getForObject("/.well-known/jwks.json", Map.class);
        assertThat(jwks).containsKey("keys");

        // 5. /me with Bearer JWT
        HttpHeaders authHeaders = new HttpHeaders();
        authHeaders.setBearerAuth(tokens.accessToken());
        ResponseEntity<UserProfileResponse> me = restTemplate.exchange(
                "/api/v1/auth/me", HttpMethod.GET, new HttpEntity<>(authHeaders), UserProfileResponse.class);
        assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(me.getBody().email()).isEqualTo("alice@bidvault.io");

        // 6. Refresh token rotation
        ResponseEntity<AuthTokenResponse> refreshed = restTemplate.postForEntity(
                "/api/v1/auth/refresh",
                new HttpEntity<>(new RefreshRequest(tokens.refreshToken()), fpHeaders),
                AuthTokenResponse.class
        );
        assertThat(refreshed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(refreshed.getBody().refreshToken()).isNotEqualTo(tokens.refreshToken());

        // 7. Reusing old refresh token -> 401
        ResponseEntity<String> reuse = restTemplate.postForEntity(
                "/api/v1/auth/refresh",
                new HttpEntity<>(new RefreshRequest(tokens.refreshToken()), fpHeaders),
                String.class
        );
        assertThat(reuse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // 8. Admin bans user -> login rejected 403
        UserEntity admin = new UserEntity();
        admin.setEmail("admin-test@bidvault.io");
        admin.setPasswordHash(passwordEncoder.encode("Admin123!"));
        admin.setFullName("Admin");
        admin.setRole(UserRole.ADMIN);
        admin.setStatus(UserStatus.ACTIVE);
        admin = userRepository.save(admin);

        HttpHeaders adminHeaders = new HttpHeaders();
        adminHeaders.setBearerAuth(jwtKeyService.signAccessToken(admin));
        ResponseEntity<UserProfileResponse> lockRes = restTemplate.exchange(
                "/api/v1/admin/users/" + reg.getBody().id() + "/status",
                HttpMethod.PATCH,
                new HttpEntity<>(new UpdateUserStatusRequest(UserStatus.LOCKED, "Fraud check"), adminHeaders),
                UserProfileResponse.class
        );
        assertThat(lockRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(lockRes.getBody().status()).isEqualTo(UserStatus.LOCKED);

        ResponseEntity<String> blockedLogin = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new HttpEntity<>(new LoginRequest("alice@bidvault.io", "Password123!"), fpHeaders),
                String.class
        );
        assertThat(blockedLogin.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }
}
