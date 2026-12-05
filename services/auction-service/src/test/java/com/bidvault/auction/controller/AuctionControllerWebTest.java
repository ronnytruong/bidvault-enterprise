package com.bidvault.auction.controller;

import com.bidvault.auction.config.I18nConfig;
import com.bidvault.auction.exception.AuctionErrorCode;
import com.bidvault.auction.model.dto.AuctionDetailResponse;
import com.bidvault.auction.model.dto.BidPlacementResponse;
import com.bidvault.auction.model.entity.AuctionStatus;
import com.bidvault.auction.service.AuctionLifecycleService;
import com.bidvault.auction.service.BidPlacementService;
import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {AuctionController.class, BidController.class, AdminAuctionController.class})
@Import(I18nConfig.class)
class AuctionControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AuctionLifecycleService lifecycleService;

    @MockitoBean
    private BidPlacementService bidPlacementService;

    private AuctionDetailResponse sampleDetail(UUID id, AuctionStatus status) {
        return new AuctionDetailResponse(
                id, UUID.randomUUID(), "Leica M6", "Mint condition", "CAMERAS",
                List.of("img1"), new BigDecimal("10000000.0000"), new BigDecimal("10000000.0000"),
                new BigDecimal("500000.0000"), null, status,
                Instant.now(), Instant.now().plusSeconds(3600), null, 0, 10, Instant.now()
        );
    }

    @Test
    void createDraftRequiresSellerOrAdminRole() throws Exception {
        String body = """
                {
                  "title": "Leica M6",
                  "description": "Film camera",
                  "category": "CAMERAS",
                  "imageUrls": ["https://cdn.example/1.jpg"],
                  "startPrice": 10000000,
                  "stepPrice": 500000,
                  "startTime": "2026-12-06T10:00:00Z",
                  "endTime": "2026-12-06T12:00:00Z"
                }
                """;

        mockMvc.perform(post("/api/v1/auctions")
                        .header(HeaderConstants.USER_ID, UUID.randomUUID().toString())
                        .header(HeaderConstants.USER_ROLE, "BIDDER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SYS_004"));

        UUID sellerId = UUID.randomUUID();
        UUID auctionId = UUID.randomUUID();
        when(lifecycleService.createDraft(eq(sellerId), any())).thenReturn(sampleDetail(auctionId, AuctionStatus.DRAFT));

        mockMvc.perform(post("/api/v1/auctions")
                        .header(HeaderConstants.USER_ID, sellerId.toString())
                        .header(HeaderConstants.USER_ROLE, "SELLER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(auctionId.toString()))
                .andExpect(jsonPath("$.status").value("DRAFT"));
    }

    @Test
    void listPublicAuctionsReturnsOk() throws Exception {
        UUID auctionId = UUID.randomUUID();
        when(lifecycleService.listPublicAuctions(any()))
                .thenReturn(new PageImpl<>(List.of(sampleDetail(auctionId, AuctionStatus.ACTIVE)), PageRequest.of(0, 20), 1));

        mockMvc.perform(get("/api/v1/auctions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].title").value("Leica M6"));
    }

    @Test
    void placeBidEnforcesDeviceFingerprintAndTranslatesErrorsToVietnamese() throws Exception {
        UUID auctionId = UUID.randomUUID();
        UUID bidderId = UUID.randomUUID();

        mockMvc.perform(post("/api/v1/auctions/{id}/bids", auctionId)
                        .header(HeaderConstants.USER_ID, bidderId.toString())
                        .header(HeaderConstants.IDEMPOTENCY_KEY, "idem-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"maxAmount\": 11000000}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("AUTH_001"));

        when(bidPlacementService.placeBid(eq(auctionId), eq(bidderId), eq(new BigDecimal("9000000")),
                eq("idem-2"), any(), eq("fp-1"), any(), any()))
                .thenThrow(new BidVaultException(AuctionErrorCode.BID_TOO_LOW));

        mockMvc.perform(post("/api/v1/auctions/{id}/bids", auctionId)
                        .header(HeaderConstants.USER_ID, bidderId.toString())
                        .header(HeaderConstants.IDEMPOTENCY_KEY, "idem-2")
                        .header(HeaderConstants.DEVICE_FINGERPRINT, "fp-1")
                        .header("Accept-Language", "vi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"maxAmount\": 9000000}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("AUC_005"))
                .andExpect(jsonPath("$.message").value("Giá đặt thấp hơn mức tối thiểu yêu cầu"));
    }

    @Test
    void placeBidSucceedsAndReturnsBidPlacementResponse() throws Exception {
        UUID auctionId = UUID.randomUUID();
        UUID bidderId = UUID.randomUUID();
        when(bidPlacementService.placeBid(eq(auctionId), eq(bidderId), eq(new BigDecimal("12000000")),
                eq("idem-3"), eq("203.0.113.5"), eq("fp-1"), eq("cid-1"), any()))
                .thenReturn(new BidPlacementResponse(
                        auctionId, bidderId, "ACCEPTED",
                        new BigDecimal("10500000.0000"), new BigDecimal("10500000.0000"),
                        bidderId, Instant.now().plusSeconds(300), true, 1, "idem-3"
                ));

        mockMvc.perform(post("/api/v1/auctions/{id}/bids", auctionId)
                        .header(HeaderConstants.USER_ID, bidderId.toString())
                        .header(HeaderConstants.IDEMPOTENCY_KEY, "idem-3")
                        .header(HeaderConstants.DEVICE_FINGERPRINT, "fp-1")
                        .header(HeaderConstants.FORWARDED_FOR, "203.0.113.5")
                        .header(HeaderConstants.CORRELATION_ID, "cid-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"maxAmount\": 12000000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.antiSniped").value(true))
                .andExpect(jsonPath("$.antiSnipeCount").value(1));
    }

    @Test
    void adminEndpointsEnforceAdminRole() throws Exception {
        UUID auctionId = UUID.randomUUID();
        mockMvc.perform(post("/api/v1/admin/auctions/{id}/freeze", auctionId)
                        .header(HeaderConstants.USER_ROLE, "SELLER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"suspicious\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SYS_004"));

        verifyNoInteractions(lifecycleService);

        when(lifecycleService.freezeAuction(eq(auctionId), eq("fraud score 92"), any()))
                .thenReturn(sampleDetail(auctionId, AuctionStatus.FROZEN));

        mockMvc.perform(post("/api/v1/admin/auctions/{id}/freeze", auctionId)
                        .header(HeaderConstants.USER_ROLE, "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"fraud score 92\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FROZEN"));
    }
}
