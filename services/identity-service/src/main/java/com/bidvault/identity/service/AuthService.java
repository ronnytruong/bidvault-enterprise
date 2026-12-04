package com.bidvault.identity.service;

import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.model.UserRole;
import com.bidvault.identity.exception.IdentityErrorCode;
import com.bidvault.identity.model.dto.AuthTokenResponse;
import com.bidvault.identity.model.dto.LoginRequest;
import com.bidvault.identity.model.dto.RefreshRequest;
import com.bidvault.identity.model.dto.RegisterRequest;
import com.bidvault.identity.model.dto.UpdateUserStatusRequest;
import com.bidvault.identity.model.dto.UserProfileResponse;
import com.bidvault.identity.model.entity.UserEntity;
import com.bidvault.identity.model.entity.UserStatus;
import com.bidvault.identity.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtKeyService jwtKeyService;
    private final RefreshTokenService refreshTokenService;

    public AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            JwtKeyService jwtKeyService,
            RefreshTokenService refreshTokenService
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtKeyService = jwtKeyService;
        this.refreshTokenService = refreshTokenService;
    }

    @Transactional
    public UserProfileResponse register(RegisterRequest request) {
        if (request.role() == UserRole.ADMIN) {
            throw new BidVaultException(IdentityErrorCode.ADMIN_REGISTRATION_FORBIDDEN);
        }
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new BidVaultException(IdentityErrorCode.EMAIL_ALREADY_EXISTS);
        }

        UserEntity user = new UserEntity();
        user.setEmail(normalizedEmail);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setFullName(request.fullName().trim());
        user.setRole(request.role());
        user.setStatus(UserStatus.ACTIVE);

        return toProfile(userRepository.save(user));
    }

    @Transactional(readOnly = true)
    public AuthTokenResponse login(LoginRequest request, String deviceFingerprint) {
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        UserEntity user = userRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new BidVaultException(IdentityErrorCode.INVALID_CREDENTIALS));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new BidVaultException(IdentityErrorCode.INVALID_CREDENTIALS);
        }
        ensureActive(user);

        String accessToken = jwtKeyService.signAccessToken(user);
        String refreshToken = refreshTokenService.issueRefreshToken(user.getId(), deviceFingerprint);
        return new AuthTokenResponse(accessToken, refreshToken, "Bearer", jwtKeyService.getAccessTokenTtlSeconds(), toProfile(user));
    }

    @Transactional(readOnly = true)
    public AuthTokenResponse refresh(RefreshRequest request, String deviceFingerprint) {
        RefreshTokenService.RotationResult rotated = refreshTokenService.rotateRefreshToken(request.refreshToken(), deviceFingerprint);
        UserEntity user = userRepository.findById(rotated.userId())
                .orElseThrow(() -> new BidVaultException(IdentityErrorCode.USER_NOT_FOUND));

        if (user.getStatus() != UserStatus.ACTIVE) {
            refreshTokenService.revokeAllUserSessions(user.getId(), true);
            throw new BidVaultException(statusErrorCode(user.getStatus()));
        }

        String accessToken = jwtKeyService.signAccessToken(user);
        return new AuthTokenResponse(accessToken, rotated.newRefreshToken(), "Bearer", jwtKeyService.getAccessTokenTtlSeconds(), toProfile(user));
    }

    public void logout(String refreshToken) {
        refreshTokenService.revokeByRefreshToken(refreshToken);
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getProfile(UUID userId) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new BidVaultException(IdentityErrorCode.USER_NOT_FOUND));
        return toProfile(user);
    }

    @Transactional
    public UserProfileResponse updateUserStatus(UUID userId, UpdateUserStatusRequest request) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new BidVaultException(IdentityErrorCode.USER_NOT_FOUND));

        user.setStatus(request.status());
        user.setLockReason(request.status() == UserStatus.ACTIVE ? null : request.reason());
        UserEntity saved = userRepository.save(user);

        if (request.status() == UserStatus.ACTIVE) {
            refreshTokenService.unblockUser(userId);
        } else {
            refreshTokenService.revokeAllUserSessions(userId, true);
        }
        return toProfile(saved);
    }

    private static void ensureActive(UserEntity user) {
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BidVaultException(statusErrorCode(user.getStatus()));
        }
    }

    private static IdentityErrorCode statusErrorCode(UserStatus status) {
        return status == UserStatus.BANNED ? IdentityErrorCode.ACCOUNT_BANNED : IdentityErrorCode.ACCOUNT_LOCKED;
    }

    private static UserProfileResponse toProfile(UserEntity user) {
        return new UserProfileResponse(user.getId(), user.getEmail(), user.getFullName(), user.getRole(), user.getStatus(), user.getCreatedAt());
    }
}
