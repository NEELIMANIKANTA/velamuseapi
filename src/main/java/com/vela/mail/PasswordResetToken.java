package com.vela.mail;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A one-time password reset link. Only a hash of the token is stored. */
@Entity
@Table(name = "password_reset_token", indexes = {
        @Index(name = "idx_prt_hash", columnList = "token_hash", unique = true),
        @Index(name = "idx_prt_user", columnList = "user_id")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PasswordResetToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** SHA-256 of the token in the link (hex). */
    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "used_at")
    private LocalDateTime usedAt;

    @Column(name = "request_ip", length = 64)
    private String requestIp;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void created() {
        createdAt = LocalDateTime.now();
    }
}
