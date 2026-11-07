package com.vela.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "users", indexes = {
    @Index(name = "idx_user_email", columnList = "email"),
    @Index(name = "idx_user_provider", columnList = "auth_provider, provider_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "salon_id")
    private Salon salon;

    @Column(nullable = false, unique = true, length = 120)
    private String email;

    @Column(name = "country_code", length = 10)
    @Builder.Default
    private String countryCode = "+1";

    @Column(length = 30)
    private String phone;

    @Column(name = "password_hash", length = 255)
    private String passwordHash; // Nullable for pure OAuth users

    @Column(name = "full_name", nullable = false, length = 120)
    private String fullName;

    // A user can hold one, multiple, or ALL roles
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "role", length = 30)
    @Builder.Default
    private Set<Role> roles = new HashSet<>();

    // Active persona during session (e.g. User switching between Stylist and Client mode)
    @Enumerated(EnumType.STRING)
    @Column(name = "active_role", length = 30)
    private Role activeRole;

    @Column(name = "auth_provider", length = 30)
    @Builder.Default
    private String authProvider = "LOCAL"; // LOCAL, GOOGLE, APPLE

    @Column(name = "provider_id", length = 100)
    private String providerId;

    @Lob
    @Column(name = "avatar_url", columnDefinition = "LONGTEXT")
    private String avatarUrl;

    @Column(name = "is_verified")
    @Builder.Default
    private Boolean verified = false;

    @Column(name = "is_active")
    @Builder.Default
    private Boolean active = true;

    public boolean isActive() {
        return Boolean.TRUE.equals(this.active);
    }

    public boolean isVerified() {
        return Boolean.TRUE.equals(this.verified);
    }

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now();
        }
        if (this.activeRole == null && this.roles != null && !this.roles.isEmpty()) {
            this.activeRole = this.roles.iterator().next();
        }
    }

    public void addRole(Role role) {
        if (this.roles == null) {
            this.roles = new HashSet<>();
        }
        this.roles.add(role);
        if (this.activeRole == null) {
            this.activeRole = role;
        }
    }

    public boolean hasRole(Role role) {
        return this.roles != null && this.roles.contains(role);
    }
}
