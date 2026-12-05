package com.bidvault.auction.controller;

import com.bidvault.auction.model.dto.BidPlacementResponse;
import com.bidvault.auction.model.dto.BidRequest;
import com.bidvault.auction.service.BidPlacementService;
import com.bidvault.common.web.constant.HeaderConstants;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auctions/{auctionId}/bids")
@RequiredArgsConstructor
public class BidController {

    private final BidPlacementService bidPlacementService;

    @PostMapping
    public BidPlacementResponse placeBid(
            @PathVariable UUID auctionId,
            @RequestHeader(HeaderConstants.USER_ID) String userIdHeader,
            @RequestHeader(HeaderConstants.IDEMPOTENCY_KEY) String idempotencyKey,
            @RequestHeader(HeaderConstants.DEVICE_FINGERPRINT) String deviceFingerprint,
            @RequestHeader(value = HeaderConstants.FORWARDED_FOR, required = false) String forwardedFor,
            @RequestHeader(value = HeaderConstants.CORRELATION_ID, required = false) String correlationId,
            @Valid @RequestBody BidRequest request
    ) {
        UUID bidderId = ControllerHeaders.parseUserId(userIdHeader);
        String key = ControllerHeaders.requireHeader(idempotencyKey, HeaderConstants.IDEMPOTENCY_KEY);
        String fingerprint = ControllerHeaders.requireHeader(deviceFingerprint, HeaderConstants.DEVICE_FINGERPRINT);
        return bidPlacementService.placeBid(
                auctionId, bidderId, request.maxAmount(), key, forwardedFor, fingerprint, correlationId, Instant.now());
    }
}
