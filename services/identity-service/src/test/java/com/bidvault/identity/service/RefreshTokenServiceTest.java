package com.bidvault.identity.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOps;
    @Mock
    private SetOperations<String, String> setOps;

    private final Map<String, String> kvStore = new HashMap<>();
    private final Map<String, Set<String>> setStore = new HashMap<>();
    private RefreshTokenService service;

    @BeforeEach
    void setUp() {
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOps);
        lenient().when(redisTemplate.opsForSet()).thenReturn(setOps);

        lenient().when(valueOps.get(anyString())).thenAnswer(inv -> kvStore.get(inv.<String>getArgument(0)));
        lenient().doAnswer(inv -> {
            kvStore.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));

        lenient().when(setOps.add(anyString(), any(String[].class))).thenAnswer(inv -> {
            String key = inv.getArgument(0);
            String val = inv.getArgument(1);
            setStore.computeIfAbsent(key, k -> new HashSet<>()).add(val);
            return 1L;
        });
        lenient().when(setOps.members(anyString())).thenAnswer(inv -> setStore.getOrDefault(inv.<String>getArgument(0), Set.of()));
        lenient().when(redisTemplate.delete(anyString())).thenAnswer(inv -> kvStore.remove(inv.<String>getArgument(0)) != null | setStore.remove(inv.<String>getArgument(0)) != null);
        lenient().when(redisTemplate.delete(any(java.util.Collection.class))).thenAnswer(inv -> {
            java.util.Collection<String> keys = inv.getArgument(0);
            long count = 0;
            for (String k : keys) {
                if (kvStore.remove(k) != null || setStore.remove(k) != null) {
                    count++;
                }
            }
            return count;
        });
        lenient().when(redisTemplate.expire(anyString(), any(Duration.class))).thenReturn(true);

        service = new RefreshTokenService(redisTemplate, Duration.ofDays(7));
    }

    @Test
    void rotatesValidTokenAndRevokesWholeFamilyOnReuse() {
        UUID userId = UUID.randomUUID();
        String firstToken = service.issueRefreshToken(userId, "fp-device-1");

        RefreshTokenService.RotationResult rotated = service.rotateRefreshToken(firstToken, "fp-device-1");
        assertThat(rotated.userId()).isEqualTo(userId);
        assertThat(rotated.newRefreshToken()).isNotBlank().isNotEqualTo(firstToken);

        // Reusing the already rotated firstToken must fail and invalidate the family (including rotated token)
        assertThatThrownBy(() -> service.rotateRefreshToken(firstToken, "fp-device-1"))
                .isInstanceOf(IdentityException.class)
                .satisfies(ex -> assertThat(((IdentityException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> service.rotateRefreshToken(rotated.newRefreshToken(), "fp-device-1"))
                .isInstanceOf(IdentityException.class);
    }

    @Test
    void rejectsMismatchedDeviceFingerprint() {
        UUID userId = UUID.randomUUID();
        String token = service.issueRefreshToken(userId, "fp-original");

        assertThatThrownBy(() -> service.rotateRefreshToken(token, "fp-attacker"))
                .isInstanceOf(IdentityException.class)
                .satisfies(ex -> assertThat(((IdentityException) ex).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }
}
