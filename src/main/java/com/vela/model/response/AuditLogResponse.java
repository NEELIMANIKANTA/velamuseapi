package com.vela.model.response;

import com.vela.entity.AuditCategory;
import com.vela.entity.AuditLog;
import com.vela.entity.AuditOperationType;
import lombok.*;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuditLogResponse {
    private Long auditId;
    private AuditOperationType operationType;
    private AuditCategory category;
    private String action;
    private String description;
    private Long actorUserId;
    private String actorEmail;
    private String actorName;
    private String actorRole;
    private String targetEntity;
    private String targetId;
    private String targetName;
    private String ipAddress;
    private String deviceName;
    private String details;
    private boolean success;
    private LocalDateTime createdAt;

    public static AuditLogResponse fromEntity(AuditLog log) {
        if (log == null) return null;
        return AuditLogResponse.builder()
                .auditId(log.getAuditId())
                .operationType(log.getOperationType())
                .category(log.getCategory())
                .action(log.getAction())
                .description(log.getDescription())
                .actorUserId(log.getActorUserId())
                .actorEmail(log.getActorEmail())
                .actorName(log.getActorName())
                .actorRole(log.getActorRole())
                .targetEntity(log.getTargetEntity())
                .targetId(log.getTargetId())
                .targetName(log.getTargetName())
                .ipAddress(log.getIpAddress())
                .deviceName(log.getDeviceName())
                .details(log.getDetails())
                .success(log.isSuccess())
                .createdAt(log.getCreatedAt())
                .build();
    }
}
