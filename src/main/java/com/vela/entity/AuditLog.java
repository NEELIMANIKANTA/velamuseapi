package com.vela.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "audit_logs", indexes = {
    @Index(name = "idx_audit_created_at", columnList = "created_at"),
    @Index(name = "idx_audit_actor_user_id", columnList = "actor_user_id"),
    @Index(name = "idx_audit_operation_type", columnList = "operation_type"),
    @Index(name = "idx_audit_category", columnList = "category")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AuditLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "audit_id")
    private Long auditId;

    @Enumerated(EnumType.STRING)
    @Column(name = "operation_type", nullable = false, length = 30)
    private AuditOperationType operationType;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 50)
    private AuditCategory category;

    @Column(nullable = false, length = 80)
    private String action;

    @Column(nullable = false, length = 500)
    private String description;

    @Column(name = "actor_user_id")
    private Long actorUserId;

    @Column(name = "actor_email", length = 150)
    private String actorEmail;

    @Column(name = "actor_name", length = 150)
    private String actorName;

    @Column(name = "actor_role", length = 50)
    private String actorRole;

    @Column(name = "target_entity", length = 80)
    private String targetEntity;

    @Column(name = "target_id", length = 80)
    private String targetId;

    @Column(name = "target_name", length = 150)
    private String targetName;

    @Column(name = "ip_address", length = 60)
    private String ipAddress;

    @Column(name = "device_name", length = 150)
    private String deviceName;

    @Column(name = "details", columnDefinition = "TEXT")
    private String details;

    @Column(name = "is_success")
    @Builder.Default
    private boolean success = true;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
