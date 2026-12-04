package com.bidvault.identity.service;

import com.bidvault.common.web.UserRole;
import com.bidvault.identity.domain.UserEntity;
import com.bidvault.identity.domain.UserRepository;
import com.bidvault.identity.domain.UserStatus;
import com.bidvault.identity.web.AuthDtos.AuthTokenResponse;
import com.bidvault.identity.web.AuthDtos.LoginRequest;
import com.bidvault.identity.web.AuthDtos.RefreshRequest;
import com.bidvault.identity.web.AuthDtos.RegisterRequest;
import com.bidvault.identity.web.AuthDtos.UpdateUserStatusRequest;
import com.bidvault.identity.web.AuthDtos.UserProfileResponse;
import org.springframework.http.HttpStatus;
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
            throw new IdentityException(HttpStatus.FORBIDDEN, "ADMIN_REGISTRATION_FORBIDDEN", "Cannot self-register ADMIN role");
        }
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new IdentityException(HttpStatus.CONFLICT, "EMAIL_ALREADY_EXISTS", "Email is already registered");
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
                .orElseThrow(() -> new IdentityException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password"));

        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new IdentityException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password");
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
                .orElseThrow(() -> new IdentityException(HttpStatus.UNAUTHORIZED, "USER_NOT_FOUND", "Account no longer exists"));

        if (user.getStatus() != UserStatus.ACTIVE) {
            refreshTokenService.revokeAllUserSessions(user.getId(), true);
            throw new IdentityException(HttpStatus.FORBIDDEN, "ACCOUNT_" + user.getStatus().name(), "Account is not active");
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
                .orElseThrow(() -> new IdentityException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found"));
        return toProfile(user);
    }

    @Transactional
    public UserProfileResponse updateUserStatus(UUID userId, UpdateUserStatusRequest request) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new IdentityException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found"));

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
            throw new IdentityException(HttpStatus.FORBIDDEN, "ACCOUNT_" + user.getStatus().name(),
                    "Account is " + user.getStatus().name().toLowerCase(Locale.ROOT));
        }
    }

    private static UserProfileResponse toProfile(UserEntity user) {
        return new UserProfileResponse(user.getId(), user.getEmail(), user.getFullName(), user.getRole(), user.getStatus(), user.getCreatedAt());
    }
}
