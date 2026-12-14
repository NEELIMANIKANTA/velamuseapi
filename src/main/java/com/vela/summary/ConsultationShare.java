package com.vela.summary;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * A secure link to a signed consultation's summary, for the client. Only a hash of the link's token is
 * kept, the link expires, and staff can turn off every link of a consultation.
 */
@Entity
@Table(name = "consultation_share", indexes = {
        @Index(name = "idx_share_token", columnList = "token_hash", unique = true),
        @Index(name = "idx_share_consultation", columnList = "consultation_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ConsultationShare {

    /** How the link was given: opened or copied (LINK), emailed (EMAIL) or texted (TEXT). */
    public enum Channel { LINK, EMAIL, TEXT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "consultation_id", nullable = false, length = 64)
    private String consultationId;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private Channel channel;

    /** Where it was sent, masked (e.g. j***@example.com, ***1234). */
    @Column(name = "sent_to", length = 120)
    private String sentTo;

    @Column(name = "created_by_user_id")
    private Long createdByUserId;

    @Column(name = "created_by_name", length = 150)
    private String createdByName;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @Column(nullable = false)
    private int views;

    @Column(name = "last_viewed_at")
    private Instant lastViewedAt;
}
