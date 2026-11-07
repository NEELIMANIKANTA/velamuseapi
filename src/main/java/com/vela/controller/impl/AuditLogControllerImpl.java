package com.vela.controller.impl;

import com.vela.controller.AuditLogController;
import com.vela.entity.AuditCategory;
import com.vela.entity.AuditOperationType;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.AuditPageResponse;
import com.vela.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequiredArgsConstructor
public class AuditLogControllerImpl implements AuditLogController {

    private final AuditLogService auditLogService;

    @Override
    public ResponseEntity<ApiResponse<AuditPageResponse>> getAuditLogs(
            String search,
            AuditOperationType operationType,
            AuditCategory category,
            Long userId,
            int page,
            int size
    ) {
        log.info("🛡️ [AUDIT CONTROLLER] Fetching audit logs - search: {}, op: {}, cat: {}, userId: {}, page: {}",
                search, operationType, category, userId, page);
        AuditPageResponse response = auditLogService.getAuditLogs(search, operationType, category, userId, page, size);
        return ResponseEntity.ok(ApiResponse.ok(response, "Audit logs retrieved successfully"));
    }
}
