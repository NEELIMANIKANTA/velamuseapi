package com.vela.service;

import com.vela.entity.AuditCategory;
import com.vela.entity.AuditOperationType;
import com.vela.model.response.AuditPageResponse;
import com.vela.model.response.AuditSummaryStats;

public interface AuditLogService {

    void log(
            AuditOperationType operationType,
            AuditCategory category,
            String action,
            String description,
            Long actorUserId,
            String actorEmail,
            String actorName,
            String actorRole,
            String targetEntity,
            String targetId,
            String targetName,
            String ipAddress,
            String details,
            boolean success
    );

    void log(
            AuditOperationType operationType,
            AuditCategory category,
            String action,
            String description,
            Long actorUserId,
            String actorEmail,
            String actorName,
            String actorRole,
            String targetEntity,
            String targetId,
            String targetName,
            String ipAddress,
            String deviceName,
            String details,
            boolean success
    );

    AuditPageResponse getAuditLogs(
            String search,
            AuditOperationType operationType,
            AuditCategory category,
            Long actorUserId,
            int page,
            int size
    );

    AuditSummaryStats getSummaryStats(Long actorUserId);
}
