package com.vela.school;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * Someone who signed up with a school's registration link and waits for approval. No account exists until the school
 * approves (so a declined email stays free to use). The password they chose is kept only as a hash.
 */
@Entity
@Table(name = "school_join_requests", indexes = {
        @Index(name = "idx_join_requests_salon", columnList = "salon_id,status"),
        @Index(name = "idx_join_requests_email", columnList = "email")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class JoinRequest {

    public enum Status { PENDING, APPROVED, DECLINED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(name = "link_id")
    private Long linkId;

    @Column(name = "full_name", nullable = false, length = 120)
    private String fullName;

    @Column(name = "email", nullable = false, length = 200)
    private String email;

    @Column(name = "country_code", length = 6)
    private String countryCode;

    @Column(name = "phone", length = 20)
    private String phone;

    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    @Column(name = "programme", length = 80)
    private String programme;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 10)
    private Status status;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decided_by_name", length = 150)
    private String decidedByName;

    @Column(name = "reason", length = 300)
    private String reason;

    /** The account made on approval. */
    @Column(name = "user_id")
    private Long userId;
}
