package com.vela.marketing;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** One automatic message to one client for one occasion (a lapse, a birthday year, a first visit): never twice. */
@Entity
@Table(name = "marketing_automation_log", uniqueConstraints = @UniqueConstraint(name = "uk_mkt_autolog", columnNames = {"automation_id", "user_id", "occasion"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AutomationLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "automation_id", nullable = false)
    private Long automationId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false, length = 20)
    private String occasion;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void created() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
