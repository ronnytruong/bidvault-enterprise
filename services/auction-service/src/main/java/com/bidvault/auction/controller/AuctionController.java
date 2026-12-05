package com.bidvault.auction.controller;

import com.bidvault.auction.model.dto.AuctionDetailResponse;
import com.bidvault.auction.model.dto.BidHistoryItemResponse;
import com.bidvault.auction.model.dto.CreateAuctionRequest;
import com.bidvault.auction.service.AuctionLifecycleService;
import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.model.UserRole;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auctions")
@RequiredArgsConstructor
public class AuctionController {

    private static final Set<UserRole> SELLER_OR_ADMIN = Set.of(UserRole.SELLER, UserRole.ADMIN);

    private final AuctionLifecycleService lifecycleService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AuctionDetailResponse createDraft(
            @RequestHeader(HeaderConstants.USER_ID) String userIdHeader,
            @RequestHeader(value = HeaderConstants.USER_ROLE, required = false) String roleHeader,
            @Valid @RequestBody CreateAuctionRequest request
    ) {
        ControllerHeaders.requireAnyRole(roleHeader, SELLER_OR_ADMIN);
        UUID sellerId = ControllerHeaders.parseUserId(userIdHeader);
        return lifecycleService.createDraft(sellerId, request);
    }

    @PostMapping("/{auctionId}/submit")
    public AuctionDetailResponse submitForReview(
            @PathVariable UUID auctionId,
            @RequestHeader(HeaderConstants.USER_ID) String userIdHeader,
            @RequestHeader(value = HeaderConstants.USER_ROLE, required = false) String roleHeader
    ) {
        ControllerHeaders.requireAnyRole(roleHeader, SELLER_OR_ADMIN);
        UUID actorId = ControllerHeaders.parseUserId(userIdHeader);
        return lifecycleService.submitForReview(auctionId, actorId);
    }

    @GetMapping
    public Page<AuctionDetailResponse> listAuctions(@PageableDefault(size = 20) Pageable pageable) {
        return lifecycleService.listPublicAuctions(pageable);
    }

    @GetMapping("/{auctionId}")
    public AuctionDetailResponse getAuction(@PathVariable UUID auctionId) {
        return lifecycleService.getAuction(auctionId);
    }

    @GetMapping("/{auctionId}/bids")
    public Page<BidHistoryItemResponse> listBids(
            @PathVariable UUID auctionId,
            @PageableDefault(size = 20) Pageable pageable
    ) {
        return lifecycleService.listBids(auctionId, pageable);
    }
}
