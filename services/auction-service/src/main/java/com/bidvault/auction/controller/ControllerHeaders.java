package com.bidvault.auction.controller;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.CommonErrorCode;
import com.bidvault.common.web.model.UserRole;

import java.util.Set;
import java.util.UUID;

final class ControllerHeaders {

    private ControllerHeaders() {
    }

    static UUID parseUserId(String raw) {
        String trimmed = requireHeader(raw, HeaderConstants.USER_ID);
        try {
            return UUID.fromString(trimmed);
        } catch (IllegalArgumentException e) {
            throw new BidVaultException(CommonErrorCode.VALIDATION_ERROR, HeaderConstants.USER_ID);
        }
    }

    static String requireHeader(String value, String headerName) {
        if (value == null || value.isBlank()) {
            throw new BidVaultException(CommonErrorCode.VALIDATION_ERROR, headerName);
        }
        return value.trim();
    }

    static void requireAnyRole(String roleHeader, Set<UserRole> allowedRoles) {
        if (roleHeader == null || roleHeader.isBlank()) {
            throw new BidVaultException(CommonErrorCode.FORBIDDEN);
        }
        for (UserRole allowed : allowedRoles) {
            if (allowed.name().equals(roleHeader.trim())) {
                return;
            }
        }
        throw new BidVaultException(CommonErrorCode.FORBIDDEN);
    }
}
