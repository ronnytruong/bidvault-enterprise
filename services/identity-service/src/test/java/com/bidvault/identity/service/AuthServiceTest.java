package com.bidvault.identity.service;

import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.model.UserRole;
import com.bidvault.identity.exception.IdentityErrorCode;
import com.bidvault.identity.model.dto.AuthTokenResponse;
import com.bidvault.identity.model.dto.LoginRequest;
import com.bidvault.identity.model.dto.RegisterRequest;
import com.bidvault.identity.model.dto.UpdateUserStatusRequest;
import com.bidvault.identity.model.entity.UserEntity;
import com.bidvault.identity.model.entity.UserStatus;
import com.bidvault.identity.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private JwtKeyService jwtKeyService;
    @Mock
    private RefreshTokenService refreshTokenService;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(userRepository, passwordEncoder, jwtKeyService, refreshTokenService);
    }

    @Test
    void rejectsAdminSelfRegistration() {
        RegisterRequest req = new RegisterRequest("admin@bidvault.io", "Secret123!", "Admin", UserRole.ADMIN);

        assertThatThrownBy(() -> authService.register(req))
                .isInstanceOf(BidVaultException.class)
                .satisfies(ex -> assertThat(((BidVaultException) ex).getErrorDescriptor()).isEqualTo(IdentityErrorCode.ADMIN_REGISTRATION_FORBIDDEN));
    }

    @Test
    void rejectsDuplicateEmailRegistrationWithConflict() {
        when(userRepository.existsByEmailIgnoreCase("alice@bidvault.io")).thenReturn(true);

        RegisterRequest req = new RegisterRequest("Alice@bidvault.io", "Secret123!", "Alice", UserRole.BIDDER);

        assertThatThrownBy(() -> authService.register(req))
                .isInstanceOf(BidVaultException.class)
                .satisfies(ex -> assertThat(((BidVaultException) ex).getErrorDescriptor()).isEqualTo(IdentityErrorCode.EMAIL_ALREADY_EXISTS));
    }

    @Test
    void loginBlockedUserReturnsForbidden() {
        UserEntity locked = new UserEntity();
        locked.setId(UUID.randomUUID());
        locked.setEmail("shill@bidvault.io");
        locked.setPasswordHash(passwordEncoder.encode("Secret123!"));
        locked.setRole(UserRole.BIDDER);
        locked.setStatus(UserStatus.LOCKED);
        locked.setCreatedAt(Instant.now());

        when(userRepository.findByEmailIgnoreCase("shill@bidvault.io")).thenReturn(Optional.of(locked));

        assertThatThrownBy(() -> authService.login(new LoginRequest("shill@bidvault.io", "Secret123!"), "fp-1"))
                .isInstanceOf(BidVaultException.class)
                .satisfies(ex -> assertThat(((BidVaultException) ex).getErrorDescriptor()).isEqualTo(IdentityErrorCode.ACCOUNT_LOCKED));
    }

    @Test
    void loginActiveUserIssuesAccessAndRefreshTokens() {
        UserEntity active = new UserEntity();
        active.setId(UUID.randomUUID());
        active.setEmail("bob@bidvault.io");
        active.setFullName("Bob");
        active.setPasswordHash(passwordEncoder.encode("Secret123!"));
        active.setRole(UserRole.SELLER);
        active.setStatus(UserStatus.ACTIVE);
        active.setCreatedAt(Instant.now());

        when(userRepository.findByEmailIgnoreCase("bob@bidvault.io")).thenReturn(Optional.of(active));
        when(jwtKeyService.signAccessToken(active)).thenReturn("jwt-token");
        when(jwtKeyService.getAccessTokenTtlSeconds()).thenReturn(900L);
        when(refreshTokenService.issueRefreshToken(active.getId(), "fp-bob")).thenReturn("refresh-token");

        AuthTokenResponse res = authService.login(new LoginRequest("bob@bidvault.io", "Secret123!"), "fp-bob");

        assertThat(res.accessToken()).isEqualTo("jwt-token");
        assertThat(res.refreshToken()).isEqualTo("refresh-token");
        assertThat(res.user().role()).isEqualTo(UserRole.SELLER);
    }

    @Test
    void adminLockingUserRevokesAllSessionsAndBlocksUser() {
        UUID userId = UUID.randomUUID();
        UserEntity user = new UserEntity();
        user.setId(userId);
        user.setEmail("suspect@bidvault.io");
        user.setFullName("Suspect");
        user.setRole(UserRole.BIDDER);
        user.setStatus(UserStatus.ACTIVE);
        user.setCreatedAt(Instant.now());

        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRepository.save(any(UserEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        var updated = authService.updateUserStatus(userId, new UpdateUserStatusRequest(UserStatus.BANNED, "Shill bidding"));

        assertThat(updated.status()).isEqualTo(UserStatus.BANNED);
        verify(refreshTokenService).revokeAllUserSessions(userId, true);
    }
}
