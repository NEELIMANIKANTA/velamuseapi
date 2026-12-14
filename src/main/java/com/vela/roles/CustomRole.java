package com.vela.roles;

import com.vela.entity.Role;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;

/**
 * A role a salon (or the admin, for every salon) names and shapes, like "Director" or "Instructor".
 * It sits on top of a built-in role, which decides the screens the person sees, and lists what they may do.
 */
@Entity
@Table(name = "custom_roles", indexes = @Index(name = "idx_custom_roles_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CustomRole {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Null: made by the admin and available to every salon. */
    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "name", nullable = false, length = 60)
    private String name;

    /**
     * Set on the roles Vela Muse makes for every school ("SCHOOL_DIRECTOR", "INSTRUCTOR"). Their
     * permissions can be changed, but they can't be deleted, so they are never made twice.
     */
    @Column(name = "system_key", length = 40)
    private String systemKey;

    @Column(name = "description", length = 300)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "base_role", nullable = false, length = 30)
    private Role baseRole;

    /** Permission names, comma separated. */
    @Column(name = "permissions", length = 1000)
    private String permissions;

    /** Standard roles: the default permissions already offered, so ones added in later releases are granted once. */
    @Column(name = "defaults_offered", length = 1000)
    private String defaultsOffered;

    @Column(name = "created_by_name", length = 150)
    private String createdByName;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void created() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void updated() {
        updatedAt = LocalDateTime.now();
    }

    public Set<Permission> permissionSet() {
        Set<Permission> out = EnumSet.noneOf(Permission.class);
        if (permissions == null || permissions.isBlank()) return out;
        for (String s : permissions.split(",")) {
            try {
                out.add(Permission.valueOf(s.trim()));
            } catch (IllegalArgumentException ignored) {
                // A permission that no longer exists is simply dropped.
            }
        }
        return out;
    }

    public void setPermissionSet(Collection<Permission> list) {
        permissions = String.join(",", list.stream().map(Enum::name).sorted().toList());
    }
}
