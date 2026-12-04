package com.bidvault.identity.controller;

import com.bidvault.identity.model.dto.UpdateUserStatusRequest;
import com.bidvault.identity.model.dto.UserProfileResponse;
import com.bidvault.identity.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUserController {

    private final AuthService authService;

    public AdminUserController(AuthService authService) {
        this.authService = authService;
    }

    @PatchMapping("/{userId}/status")
    public UserProfileResponse updateStatus(
            @PathVariable UUID userId,
            @Valid @RequestBody UpdateUserStatusRequest request
    ) {
        return authService.updateUserStatus(userId, request);
    }
}
