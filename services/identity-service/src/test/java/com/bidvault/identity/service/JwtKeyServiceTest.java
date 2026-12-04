package com.bidvault.identity.service;

import com.bidvault.common.web.model.UserRole;
import com.bidvault.identity.model.entity.RsaSigningKeyEntity;
import com.bidvault.identity.model.entity.UserEntity;
import com.bidvault.identity.model.entity.UserStatus;
import com.bidvault.identity.repository.RsaSigningKeyRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtKeyServiceTest {

    @Mock
    private RsaSigningKeyRepository signingKeyRepository;

    @Test
    void generatesKeyOnStartupAndSignsVerifiableJwtWithJwks() {
        when(signingKeyRepository.findFirstByActiveTrueOrderByCreatedAtDesc()).thenReturn(Optional.empty());
        when(signingKeyRepository.save(any(RsaSigningKeyEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        JwtKeyService service = new JwtKeyService(signingKeyRepository, "http://localhost:8081", Duration.ofMinutes(15));

        UserEntity user = new UserEntity();
        user.setId(UUID.randomUUID());
        user.setEmail("bidder@bidvault.io");
        user.setRole(UserRole.BIDDER);
        user.setStatus(UserStatus.ACTIVE);

        String token = service.signAccessToken(user);
        JwtDecoder decoder = service.createJwtDecoder();
        Jwt decoded = decoder.decode(token);

        assertThat(decoded.getSubject()).isEqualTo(user.getId().toString());
        assertThat(decoded.getClaimAsString("email")).isEqualTo("bidder@bidvault.io");
        assertThat(decoded.getClaimAsString("role")).isEqualTo("BIDDER");
        assertThat(service.getAccessTokenTtlSeconds()).isEqualTo(900L);

        Map<String, Object> jwkSet = service.getPublicJwkSet();
        assertThat(jwkSet).containsKey("keys");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> keys = (List<Map<String, Object>>) jwkSet.get("keys");
        assertThat(keys).hasSize(1);
        assertThat(keys.getFirst()).containsEntry("kty", "RSA");
        assertThat(keys.getFirst()).doesNotContainKey("d");

        verify(signingKeyRepository).save(any(RsaSigningKeyEntity.class));
    }
}
