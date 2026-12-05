package com.bidvault.wallet.controller;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.CommonErrorCode;
import com.bidvault.wallet.model.dto.DepositRequest;
import com.bidvault.wallet.model.dto.LedgerEntryResponse;
import com.bidvault.wallet.model.dto.WalletBalanceResponse;
import com.bidvault.wallet.model.dto.WithdrawRequest;
import com.bidvault.wallet.service.WalletCommandService;
import com.bidvault.wallet.service.WalletQueryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/wallets")
@RequiredArgsConstructor
public class WalletController {

    private final WalletCommandService walletCommandService;
    private final WalletQueryService walletQueryService;

    @GetMapping("/me")
    public WalletBalanceResponse getMyBalance(@RequestHeader(HeaderConstants.USER_ID) String userIdHeader) {
        return walletQueryService.getBalance(parseUserId(userIdHeader));
    }

    @GetMapping("/me/ledger")
    public Page<LedgerEntryResponse> getMyLedger(
            @RequestHeader(HeaderConstants.USER_ID) String userIdHeader,
            @PageableDefault(size = 20) Pageable pageable
    ) {
        return walletQueryService.getLedgerHistory(parseUserId(userIdHeader), pageable);
    }

    @PostMapping("/deposit")
    public WalletBalanceResponse deposit(
            @RequestHeader(HeaderConstants.USER_ID) String userIdHeader,
            @RequestHeader(HeaderConstants.IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody DepositRequest request
    ) {
        UUID userId = parseUserId(userIdHeader);
        String key = requireHeader(idempotencyKey, HeaderConstants.IDEMPOTENCY_KEY);
        return walletCommandService.deposit(userId, request.amount(), key);
    }

    @PostMapping("/withdraw")
    public WalletBalanceResponse withdraw(
            @RequestHeader(HeaderConstants.USER_ID) String userIdHeader,
            @RequestHeader(HeaderConstants.IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody WithdrawRequest request
    ) {
        UUID userId = parseUserId(userIdHeader);
        String key = requireHeader(idempotencyKey, HeaderConstants.IDEMPOTENCY_KEY);
        return walletCommandService.withdraw(userId, request.amount(), key);
    }

    private static UUID parseUserId(String raw) {
        String trimmed = requireHeader(raw, HeaderConstants.USER_ID);
        try {
            return UUID.fromString(trimmed);
        } catch (IllegalArgumentException e) {
            throw new BidVaultException(CommonErrorCode.VALIDATION_ERROR, HeaderConstants.USER_ID);
        }
    }

    private static String requireHeader(String value, String headerName) {
        if (value == null || value.isBlank()) {
            throw new BidVaultException(CommonErrorCode.VALIDATION_ERROR, headerName);
        }
        return value.trim();
    }
}
