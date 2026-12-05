package com.bidvault.aifraud.dlq.controller;

import com.bidvault.aifraud.dlq.model.dto.DlqMessageResponse;
import com.bidvault.aifraud.dlq.model.entity.DlqMessageStatus;
import com.bidvault.aifraud.dlq.service.DlqAdminService;
import com.bidvault.common.web.constant.HeaderConstants;
import com.bidvault.common.web.exception.BidVaultException;
import com.bidvault.common.web.exception.CommonErrorCode;
import com.bidvault.common.web.model.UserRole;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/dlq")
@RequiredArgsConstructor
public class DlqAdminController {

    private final DlqAdminService dlqAdminService;

    @GetMapping
    public Page<DlqMessageResponse> list(
            @RequestHeader(value = HeaderConstants.USER_ROLE, required = false) String userRole,
            @RequestParam(required = false) DlqMessageStatus status,
            @PageableDefault(size = 20) Pageable pageable
    ) {
        requireAdmin(userRole);
        return dlqAdminService.list(status, pageable);
    }

    @PostMapping("/{id}/replay")
    public DlqMessageResponse replay(
            @PathVariable UUID id,
            @RequestHeader(value = HeaderConstants.USER_ROLE, required = false) String userRole
    ) {
        requireAdmin(userRole);
        return dlqAdminService.replay(id);
    }

    @PostMapping("/{id}/compensate")
    public DlqMessageResponse markCompensated(
            @PathVariable UUID id,
            @RequestHeader(value = HeaderConstants.USER_ROLE, required = false) String userRole
    ) {
        requireAdmin(userRole);
        return dlqAdminService.resolveStatus(id, DlqMessageStatus.COMPENSATED);
    }

    @PostMapping("/{id}/ignore")
    public DlqMessageResponse markIgnored(
            @PathVariable UUID id,
            @RequestHeader(value = HeaderConstants.USER_ROLE, required = false) String userRole
    ) {
        requireAdmin(userRole);
        return dlqAdminService.resolveStatus(id, DlqMessageStatus.IGNORED);
    }

    private static void requireAdmin(String userRole) {
        if (!UserRole.ADMIN.name().equals(userRole)) {
            throw new BidVaultException(CommonErrorCode.FORBIDDEN);
        }
    }
}
