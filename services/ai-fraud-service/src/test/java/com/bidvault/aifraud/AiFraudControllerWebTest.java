package com.bidvault.aifraud;

import com.bidvault.aifraud.config.I18nConfig;
import com.bidvault.aifraud.dlq.controller.DlqAdminController;
import com.bidvault.aifraud.dlq.model.dto.DlqMessageResponse;
import com.bidvault.aifraud.dlq.model.entity.DlqMessageStatus;
import com.bidvault.aifraud.dlq.service.DlqAdminService;
import com.bidvault.aifraud.exception.AiFraudErrorCode;
import com.bidvault.aifraud.search.controller.AuctionSearchController;
import com.bidvault.aifraud.search.model.dto.AuctionDocument;
import com.bidvault.aifraud.search.model.dto.AuctionSearchResponse;
import com.bidvault.aifraud.search.service.AuctionSearchStore;
import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {DlqAdminController.class, AuctionSearchController.class})
@Import(I18nConfig.class)
class AiFraudControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DlqAdminService dlqAdminService;

    @MockitoBean
    private AuctionSearchStore searchStore;

    @Test
    void adminDlqRejectsNonAdminWithForbidden() throws Exception {
        mockMvc.perform(get("/api/v1/admin/dlq")
                        .header(HeaderConstants.USER_ROLE, "BIDDER"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SYS_004"));

        verifyNoInteractions(dlqAdminService);
    }

    @Test
    void adminDlqReplayTranslatesAlreadyResolvedToVietnamese() throws Exception {
        UUID id = UUID.randomUUID();
        when(dlqAdminService.replay(id)).thenThrow(new BidVaultException(AiFraudErrorCode.DLQ_ALREADY_RESOLVED));

        mockMvc.perform(post("/api/v1/admin/dlq/{id}/replay", id)
                        .header(HeaderConstants.USER_ROLE, "ADMIN")
                        .header("Accept-Language", "vi"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("AI_002"))
                .andExpect(jsonPath("$.message").value("Bản tin DLQ này đã được xử lý trước đó"));
    }

    @Test
    void adminDlqReplayReturnsReplayedMessageAndPublicSearchReturnsHits() throws Exception {
        UUID id = UUID.randomUUID();
        when(dlqAdminService.replay(id)).thenReturn(new DlqMessageResponse(
                id, "wallet.commands", "wallet.commands.DLT", 0, 1L, "k", "{}", "err",
                DlqMessageStatus.REPLAYED, Instant.now(), Instant.now()
        ));

        mockMvc.perform(post("/api/v1/admin/dlq/{id}/replay", id)
                        .header(HeaderConstants.USER_ROLE, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REPLAYED"));

        UUID auctionId = UUID.randomUUID();
        when(searchStore.search(any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new AuctionSearchResponse(List.of(new AuctionDocument(
                        auctionId, UUID.randomUUID(), "Seiko 6139", "Pogue", "WATCHES",
                        "ACTIVE", new BigDecimal("8500000.0000"), Instant.now()
                )), 1L, 0, 20));

        mockMvc.perform(get("/api/v1/auctions/search?q=Seiko"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.hits[0].title").value("Seiko 6139"));
    }
}
