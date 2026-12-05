package com.bidvault.wallet.controller;

import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.CommonErrorCode;
import com.bidvault.common.web.model.UserRole;
import com.bidvault.wallet.model.dto.ReconciliationReportResponse;
import com.bidvault.wallet.service.ReconciliationService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/wallets")
@RequiredArgsConstructor
public class AdminWalletController {

    private final ReconciliationService reconciliationService;

    @GetMapping("/reconciliation")
    public ReconciliationReportResponse verifyReconciliation(
            @RequestHeader(value = HeaderConstants.USER_ROLE, required = false) String userRole
    ) {
        if (!UserRole.ADMIN.name().equals(userRole)) {
            throw new BidVaultException(CommonErrorCode.FORBIDDEN);
        }
        return reconciliationService.verifyInvariants();
    }
}
