package com.bidvault.identity.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class RefreshTokenService {

    public record RotationResult(UUID userId, String newRefreshToken) {
    }

    private static final String PREFIX_TOKEN = "auth:refresh:";
    private static final String PREFIX_FAMILY = "auth:family:";
    private static final String PREFIX_USER_FAMILIES = "auth:user_families:";
    private static final String PREFIX_BLOCKED_USER = "auth:blocked:";
    private static final Duration BLOCK_TTL = Duration.ofDays(30);

    private final StringRedisTemplate redisTemplate;
    private final Duration refreshTokenTtl;
    private final SecureRandom secureRandom = new SecureRandom();

    public RefreshTokenService(
            StringRedisTemplate redisTemplate,
            @Value("${bidvault.jwt.refresh-token-ttl:7d}") Duration refreshTokenTtl
    ) {
        this.redisTemplate = redisTemplate;
        this.refreshTokenTtl = refreshTokenTtl;
    }

    public String issueRefreshToken(UUID userId, String deviceFingerprint) {
        String familyId = UUID.randomUUID().toString();
        return createAndStoreToken(userId, familyId, deviceFingerprint);
    }

    public RotationResult rotateRefreshToken(String rawRefreshToken, String deviceFingerprint) {
        String tokenHash = sha256(rawRefreshToken);
        String key = PREFIX_TOKEN + tokenHash;
        String stored = redisTemplate.opsForValue().get(key);
        if (stored == null) {
            throw new IdentityException(HttpStatus.UNAUTHORIZED, "INVALID_REFRESH_TOKEN", "Refresh token is invalid or expired");
        }

        TokenRecord record = parseRecord(stored);
        if ("USED".equals(record.status())) {
            // Token reuse indicates theft or replay; revoke entire token family immediately.
            revokeFamily(record.familyId());
            throw new IdentityException(HttpStatus.UNAUTHORIZED, "REFRESH_TOKEN_REUSED", "Refresh token reuse detected; session revoked");
        }

        if (!record.deviceFingerprint().equals(deviceFingerprint)) {
            revokeFamily(record.familyId());
            throw new IdentityException(HttpStatus.UNAUTHORIZED, "DEVICE_MISMATCH", "Device fingerprint mismatch");
        }

        // Mark current token USED while retaining it until TTL so subsequent replay triggers family revocation.
        redisTemplate.opsForValue().set(key, encodeRecord("USED", record.userId(), record.familyId(), record.deviceFingerprint()), refreshTokenTtl);
        String newToken = createAndStoreToken(record.userId(), record.familyId(), deviceFingerprint);
        return new RotationResult(record.userId(), newToken);
    }

    public void revokeByRefreshToken(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        String stored = redisTemplate.opsForValue().get(PREFIX_TOKEN + sha256(rawRefreshToken));
        if (stored != null) {
            revokeFamily(parseRecord(stored).familyId());
        }
    }

    public void revokeAllUserSessions(UUID userId, boolean blockUser) {
        String userFamiliesKey = PREFIX_USER_FAMILIES + userId;
        Set<String> families = redisTemplate.opsForSet().members(userFamiliesKey);
        if (families != null) {
            for (String familyId : families) {
                revokeFamily(familyId);
            }
        }
        redisTemplate.delete(userFamiliesKey);
        if (blockUser) {
            redisTemplate.opsForValue().set(PREFIX_BLOCKED_USER + userId, "1", BLOCK_TTL);
        }
    }

    public void unblockUser(UUID userId) {
        redisTemplate.delete(PREFIX_BLOCKED_USER + userId);
    }

    private String createAndStoreToken(UUID userId, String familyId, String deviceFingerprint) {
        byte[] rawBytes = new byte[32];
        secureRandom.nextBytes(rawBytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(rawBytes);
        String tokenHash = sha256(rawToken);

        redisTemplate.opsForValue().set(
                PREFIX_TOKEN + tokenHash,
                encodeRecord("ACTIVE", userId, familyId, deviceFingerprint),
                refreshTokenTtl
        );

        String familyKey = PREFIX_FAMILY + familyId;
        redisTemplate.opsForSet().add(familyKey, tokenHash);
        redisTemplate.expire(familyKey, refreshTokenTtl);

        String userFamiliesKey = PREFIX_USER_FAMILIES + userId;
        redisTemplate.opsForSet().add(userFamiliesKey, familyId);
        redisTemplate.expire(userFamiliesKey, refreshTokenTtl);

        return rawToken;
    }

    private void revokeFamily(String familyId) {
        String familyKey = PREFIX_FAMILY + familyId;
        Set<String> hashes = redisTemplate.opsForSet().members(familyKey);
        if (hashes != null && !hashes.isEmpty()) {
            List<String> keysToDelete = new ArrayList<>(hashes.size() + 1);
            for (String hash : hashes) {
                keysToDelete.add(PREFIX_TOKEN + hash);
            }
            keysToDelete.add(familyKey);
            redisTemplate.delete(keysToDelete);
        } else {
            redisTemplate.delete(familyKey);
        }
    }

    private record TokenRecord(String status, UUID userId, String familyId, String deviceFingerprint) {
    }

    private static String encodeRecord(String status, UUID userId, String familyId, String fp) {
        String b64Fp = Base64.getUrlEncoder().withoutPadding().encodeToString(fp.getBytes(StandardCharsets.UTF_8));
        return status + "|" + userId + "|" + familyId + "|" + b64Fp;
    }

    private static TokenRecord parseRecord(String raw) {
        String[] parts = raw.split("\\|", 4);
        String fp = new String(Base64.getUrlDecoder().decode(parts[3]), StandardCharsets.UTF_8);
        return new TokenRecord(parts[0], UUID.fromString(parts[1]), parts[2], fp);
    }

    private static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
