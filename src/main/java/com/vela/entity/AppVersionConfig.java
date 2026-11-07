package com.vela.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "app_version_configs")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AppVersionConfig {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false, unique = true, length = 30)
    private PlatformType platform;

    @Column(name = "latest_version", nullable = false, length = 30)
    private String latestVersion;

    @Column(name = "min_supported_version", nullable = false, length = 30)
    private String minSupportedVersion;

    @Column(name = "force_update", nullable = false)
    @Builder.Default
    private Boolean forceUpdate = false;

    @Column(name = "maintenance_mode", nullable = false)
    @Builder.Default
    private Boolean maintenanceMode = false;

    @Column(name = "maintenance_title", length = 150)
    private String maintenanceTitle;

    @Column(name = "maintenance_message", length = 500)
    private String maintenanceMessage;

    @Column(name = "update_title", length = 150)
    private String updateTitle;

    @Column(name = "update_message", length = 500)
    private String updateMessage;

    @Column(name = "update_url", length = 500)
    private String updateUrl;

    @Column(name = "created_at", nullable = false, updatable = false)
    @Builder.Default
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (forceUpdate == null) forceUpdate = false;
        if (maintenanceMode == null) maintenanceMode = false;
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
