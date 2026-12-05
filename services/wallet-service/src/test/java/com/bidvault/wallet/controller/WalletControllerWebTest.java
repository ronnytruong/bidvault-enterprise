package com.bidvault.wallet.controller;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.wallet.config.I18nConfig;
import com.bidvault.wallet.exception.GlobalExceptionHandler;
import com.bidvault.wallet.exception.WalletErrorCode;
import com.bidvault.wallet.model.dto.LedgerEntryResponse;
import com.bidvault.wallet.model.dto.ReconciliationReportResponse;
import com.bidvault.wallet.model.dto.WalletBalanceResponse;
import com.bidvault.wallet.model.entity.AccountBucket;
import com.bidvault.wallet.model.entity.EntryDirection;
import com.bidvault.wallet.model.entity.EntryType;
import com.bidvault.wallet.model.entity.WalletType;
import com.bidvault.wallet.service.ReconciliationService;
import com.bidvault.wallet.service.WalletCommandService;
import com.bidvault.wallet.service.WalletQueryService;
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

@WebMvcTest(controllers = {WalletController.class, AdminWalletController.class})
@Import({I18nConfig.class, GlobalExceptionHandler.class})
class WalletControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private WalletCommandService walletCommandService;

    @MockitoBean
    private WalletQueryService walletQueryService;

    @MockitoBean
    private ReconciliationService reconciliationService;

    @Test
    void getMyBalanceReturnsWalletSnapshot() throws Exception {
        UUID userId = UUID.randomUUID();
        when(walletQueryService.getBalance(userId)).thenReturn(new WalletBalanceResponse(
                userId, WalletType.USER, new BigDecimal("5000000.0000"), new BigDecimal("1000000.0000"), Instant.now()));

        mockMvc.perform(get("/api/v1/wallets/me")
                        .header(HeaderConstants.USER_ID, userId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(userId.toString()))
                .andExpect(jsonPath("$.walletType").value("USER"))
                .andExpect(jsonPath("$.availableBalance").value(5000000.0))
                .andExpect(jsonPath("$.frozenBalance").value(1000000.0));
    }

    @Test
    void getMyLedgerReturnsPagedEntries() throws Exception {
        UUID userId = UUID.randomUUID();
        LedgerEntryResponse entry = new LedgerEntryResponse(
                UUID.randomUUID(),
                AccountBucket.AVAILABLE,
                EntryType.DEPOSIT,
                EntryDirection.CREDIT,
                new BigDecimal("500000.0000"),
                new BigDecimal("500000.0000"),
                userId,
                "dep-1",
                Instant.now()
        );
        when(walletQueryService.getLedgerHistory(eq(userId), any()))
                .thenReturn(new PageImpl<>(List.of(entry), PageRequest.of(0, 10), 1));

        mockMvc.perform(get("/api/v1/wallets/me/ledger?page=0&size=10")
                        .header(HeaderConstants.USER_ID, userId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].entryType").value("DEPOSIT"))
                .andExpect(jsonPath("$.content[0].idempotencyKey").value("dep-1"));
    }

    @Test
    void depositRequiresIdempotencyKeyHeader() throws Exception {
        mockMvc.perform(post("/api/v1/wallets/deposit")
                        .header(HeaderConstants.USER_ID, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 500000}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_001"));

        verifyNoInteractions(walletCommandService);
    }

    @Test
    void depositTranslatesInvalidAmountToVietnamese() throws Exception {
        UUID userId = UUID.randomUUID();
        when(walletCommandService.deposit(eq(userId), eq(new BigDecimal("100.12345")), eq("dep-bad")))
                .thenThrow(new BidVaultException(WalletErrorCode.INVALID_AMOUNT));

        mockMvc.perform(post("/api/v1/wallets/deposit")
                        .header(HeaderConstants.USER_ID, userId.toString())
                        .header(HeaderConstants.IDEMPOTENCY_KEY, "dep-bad")
                        .header("Accept-Language", "vi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 100.12345}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("WAL_001"))
                .andExpect(jsonPath("$.message").value("Số tiền phải lớn hơn 0 và tối đa 4 chữ số thập phân"));
    }

    @Test
    void withdrawRejectsZeroOrNegativeAmountViaBeanValidation() throws Exception {
        mockMvc.perform(post("/api/v1/wallets/withdraw")
                        .header(HeaderConstants.USER_ID, UUID.randomUUID().toString())
                        .header(HeaderConstants.IDEMPOTENCY_KEY, "wdr-zero")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("SYS_001"));

        verifyNoInteractions(walletCommandService);
    }

    @Test
    void depositAndWithdrawDelegateToCommandService() throws Exception {
        UUID userId = UUID.randomUUID();
        when(walletCommandService.deposit(eq(userId), eq(new BigDecimal("500000")), eq("dep-1")))
                .thenReturn(new WalletBalanceResponse(
                        userId, WalletType.USER, new BigDecimal("500000.0000"), BigDecimal.ZERO.setScale(4), Instant.now()));
        when(walletCommandService.withdraw(eq(userId), eq(new BigDecimal("100000")), eq("wdr-1")))
                .thenReturn(new WalletBalanceResponse(
                        userId, WalletType.USER, new BigDecimal("400000.0000"), BigDecimal.ZERO.setScale(4), Instant.now()));

        mockMvc.perform(post("/api/v1/wallets/deposit")
                        .header(HeaderConstants.USER_ID, userId.toString())
                        .header(HeaderConstants.IDEMPOTENCY_KEY, "dep-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 500000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableBalance").value(500000.0));

        mockMvc.perform(post("/api/v1/wallets/withdraw")
                        .header(HeaderConstants.USER_ID, userId.toString())
                        .header(HeaderConstants.IDEMPOTENCY_KEY, "wdr-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 100000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableBalance").value(400000.0));
    }

    @Test
    void adminReconciliationRejectsNonAdminWithForbidden() throws Exception {
        mockMvc.perform(get("/api/v1/admin/wallets/reconciliation")
                        .header(HeaderConstants.USER_ROLE, "BIDDER"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("SYS_004"));

        verifyNoInteractions(reconciliationService);
    }

    @Test
    void adminReconciliationAllowsAdminRole() throws Exception {
        when(reconciliationService.verifyInvariants()).thenReturn(new ReconciliationReportResponse(
                true, 0L, 0L, 0L, BigDecimal.ZERO.setScale(4),
                new BigDecimal("1000000.0000"), new BigDecimal("1000000.0000")
        ));

        mockMvc.perform(get("/api/v1/admin/wallets/reconciliation")
                        .header(HeaderConstants.USER_ROLE, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balanced").value(true))
                .andExpect(jsonPath("$.totalActiveHeldAmount").value(1000000.0));
    }
}
