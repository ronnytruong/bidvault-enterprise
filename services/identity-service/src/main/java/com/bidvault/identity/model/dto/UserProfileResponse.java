package com.bidvault.identity.model.dto;

import com.bidvault.common.web.model.UserRole;
import com.bidvault.identity.model.entity.UserStatus;

import java.time.Instant;
import java.util.UUID;

public record UserProfileResponse(
        UUID id,
        String email,
        String fullName,
        UserRole role,
        UserStatus status,
        Instant createdAt
) {
}
