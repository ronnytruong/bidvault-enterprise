package com.bidvault.identity.service;

import com.bidvault.identity.model.entity.RsaSigningKeyEntity;
import com.bidvault.identity.model.entity.UserEntity;
import com.bidvault.identity.repository.RsaSigningKeyRepository;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Service;

import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.UUID;

@Service
public class JwtKeyService {

    private final RsaSigningKeyRepository signingKeyRepository;
    private final String issuer;
    private final Duration accessTokenTtl;
    private volatile RSAKey activeKey;

    public JwtKeyService(
            RsaSigningKeyRepository signingKeyRepository,
            @Value("${bidvault.jwt.issuer:http://localhost:8081}") String issuer,
            @Value("${bidvault.jwt.access-token-ttl:15m}") Duration accessTokenTtl
    ) {
        this.signingKeyRepository = signingKeyRepository;
        this.issuer = issuer;
        this.accessTokenTtl = accessTokenTtl;
    }

    public String signAccessToken(UserEntity user) {
        RSAKey key = getOrInitKey();
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(user.getId().toString())
                .issuer(issuer)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(accessTokenTtl)))
                .jwtID(UUID.randomUUID().toString())
                .claim("email", user.getEmail())
                .claim("role", user.getRole().name())
                .build();

        try {
            JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(key.getKeyID())
                    .build();
            SignedJWT signedJwt = new SignedJWT(header, claims);
            signedJwt.sign(new RSASSASigner(key.toPrivateKey()));
            return signedJwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to sign JWT", e);
        }
    }

    public Map<String, Object> getPublicJwkSet() {
        return new JWKSet(getOrInitKey().toPublicJWK()).toJSONObject();
    }

    public JwtDecoder createJwtDecoder() {
        try {
            return NimbusJwtDecoder.withPublicKey(getOrInitKey().toRSAPublicKey()).build();
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to create JwtDecoder", e);
        }
    }

    public long getAccessTokenTtlSeconds() {
        return accessTokenTtl.toSeconds();
    }

    private RSAKey getOrInitKey() {
        RSAKey cached = this.activeKey;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            if (this.activeKey != null) {
                return this.activeKey;
            }
            this.activeKey = signingKeyRepository.findFirstByActiveTrueOrderByCreatedAtDesc()
                    .map(this::fromEntity)
                    .orElseGet(this::generateAndPersistKey);
            return this.activeKey;
        }
    }

    private RSAKey generateAndPersistKey() {
        try {
            String kid = "bidvault-" + UUID.randomUUID();
            RSAKey generated = new RSAKeyGenerator(2048)
                    .keyID(kid)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .generate();

            RsaSigningKeyEntity entity = new RsaSigningKeyEntity();
            entity.setKid(kid);
            entity.setPublicKeyPem(encodeBase64(generated.toRSAPublicKey().getEncoded()));
            entity.setPrivateKeyPem(encodeBase64(generated.toPrivateKey().getEncoded()));
            entity.setActive(true);
            signingKeyRepository.save(entity);
            return generated;
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to generate RSA signing key", e);
        }
    }

    private RSAKey fromEntity(RsaSigningKeyEntity entity) {
        try {
            KeyFactory kf = KeyFactory.getInstance("RSA");
            RSAPublicKey pub = (RSAPublicKey) kf.generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder().decode(entity.getPublicKeyPem())));
            RSAPrivateKey priv = (RSAPrivateKey) kf.generatePrivate(
                    new PKCS8EncodedKeySpec(Base64.getDecoder().decode(entity.getPrivateKeyPem())));
            return new RSAKey.Builder(pub)
                    .privateKey(priv)
                    .keyID(entity.getKid())
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .build();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load persisted RSA key " + entity.getKid(), e);
        }
    }

    private static String encodeBase64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
