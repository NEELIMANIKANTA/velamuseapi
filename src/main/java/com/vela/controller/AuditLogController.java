package com.vela.controller;

import com.vela.entity.AuditCategory;
import com.vela.entity.AuditOperationType;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.AuditPageResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@RequestMapping("/api/v1/audit-logs")
public interface AuditLogController {

    @GetMapping
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasRole('ADMIN')")
    ResponseEntity<ApiResponse<AuditPageResponse>> getAuditLogs(
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(name = "operationType", required = false) AuditOperationType operationType,
            @RequestParam(name = "category", required = false) AuditCategory category,
            @RequestParam(name = "userId", required = false) Long userId,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size
    );
}
