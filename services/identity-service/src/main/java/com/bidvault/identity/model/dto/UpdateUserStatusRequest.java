package com.bidvault.identity.model.dto;

import com.bidvault.identity.model.entity.UserStatus;
import jakarta.validation.constraints.NotNull;

public record UpdateUserStatusRequest(
        @NotNull UserStatus status,
        String reason
) {
}
