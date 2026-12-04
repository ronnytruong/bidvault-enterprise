package com.bidvault.identity.controller;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.CommonErrorCode;
import com.bidvault.identity.model.dto.AuthTokenResponse;
import com.bidvault.identity.model.dto.LoginRequest;
import com.bidvault.identity.model.dto.LogoutRequest;
import com.bidvault.identity.model.dto.RefreshRequest;
import com.bidvault.identity.model.dto.RegisterRequest;
import com.bidvault.identity.model.dto.UserProfileResponse;
import com.bidvault.identity.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserProfileResponse register(
            @Valid @RequestBody RegisterRequest request,
            @RequestHeader(value = HeaderConstants.DEVICE_FINGERPRINT, required = false) String deviceFingerprint
    ) {
        requireFingerprint(deviceFingerprint);
        return authService.register(request);
    }

    @PostMapping("/login")
    public AuthTokenResponse login(
            @Valid @RequestBody LoginRequest request,
            @RequestHeader(value = HeaderConstants.DEVICE_FINGERPRINT, required = false) String deviceFingerprint
    ) {
        return authService.login(request, requireFingerprint(deviceFingerprint));
    }

    @PostMapping("/refresh")
    public AuthTokenResponse refresh(
            @Valid @RequestBody RefreshRequest request,
            @RequestHeader(value = HeaderConstants.DEVICE_FINGERPRINT, required = false) String deviceFingerprint
    ) {
        return authService.refresh(request, requireFingerprint(deviceFingerprint));
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@Valid @RequestBody LogoutRequest request) {
        authService.logout(request.refreshToken());
    }

    @GetMapping("/me")
    public UserProfileResponse me(@AuthenticationPrincipal Jwt jwt) {
        return authService.getProfile(UUID.fromString(jwt.getSubject()));
    }

    private static String requireFingerprint(String fp) {
        if (fp == null || fp.isBlank() || fp.length() > 128) {
            throw new BidVaultException(CommonErrorCode.MISSING_DEVICE_FINGERPRINT);
        }
        return fp.trim();
    }
}
