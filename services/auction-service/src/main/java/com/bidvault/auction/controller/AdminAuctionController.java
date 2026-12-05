package com.bidvault.auction.controller;

import com.bidvault.auction.model.dto.AuctionDetailResponse;
import com.bidvault.auction.model.dto.FreezeAuctionRequest;
import com.bidvault.auction.service.AuctionLifecycleService;
import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.model.UserRole;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/auctions")
@RequiredArgsConstructor
public class AdminAuctionController {

    private static final Set<UserRole> ADMIN_ONLY = Set.of(UserRole.ADMIN);

    private final AuctionLifecycleService lifecycleService;

    @PostMapping("/{auctionId}/approve")
    public AuctionDetailResponse approveAuction(
            @PathVariable UUID auctionId,
            @RequestHeader(value = HeaderConstants.USER_ROLE, required = false) String userRole
    ) {
        ControllerHeaders.requireAnyRole(userRole, ADMIN_ONLY);
        return lifecycleService.approveAuction(auctionId, Instant.now());
    }

    @PostMapping("/{auctionId}/freeze")
    public AuctionDetailResponse freezeAuction(
            @PathVariable UUID auctionId,
            @RequestHeader(value = HeaderConstants.USER_ROLE, required = false) String userRole,
            @Valid @RequestBody(required = false) FreezeAuctionRequest request
    ) {
        ControllerHeaders.requireAnyRole(userRole, ADMIN_ONLY);
        String reason = request != null ? request.reason() : null;
        return lifecycleService.freezeAuction(auctionId, reason, Instant.now());
    }

    @PostMapping("/{auctionId}/unfreeze")
    public AuctionDetailResponse unfreezeAuction(
            @PathVariable UUID auctionId,
            @RequestHeader(value = HeaderConstants.USER_ROLE, required = false) String userRole
    ) {
        ControllerHeaders.requireAnyRole(userRole, ADMIN_ONLY);
        return lifecycleService.unfreezeAuction(auctionId, Instant.now());
    }
}
