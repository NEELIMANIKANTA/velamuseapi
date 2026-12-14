package com.vela.roles;

import com.vela.entity.Role;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** The custom role a person holds for one of their built-in roles (at most one per built-in role). */
@Entity
@Table(name = "user_custom_roles",
        uniqueConstraints = @UniqueConstraint(name = "uk_user_custom_role", columnNames = {"user_id", "base_role"}),
        indexes = @Index(name = "idx_user_custom_roles_role", columnList = "custom_role_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserCustomRole {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "base_role", nullable = false, length = 30)
    private Role baseRole;

    @Column(name = "custom_role_id", nullable = false)
    private Long customRoleId;

    @Column(name = "assigned_by_name", length = 150)
    private String assignedByName;

    @Column(name = "assigned_at")
    private LocalDateTime assignedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        assignedAt = LocalDateTime.now();
    }
}
