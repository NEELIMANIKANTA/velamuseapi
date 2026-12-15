package com.vela.marketing;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** One client on one channel of a campaign: queued, sent, failed or skipped (with the reason). */
@Entity
@Table(name = "marketing_recipient", indexes = {
        @Index(name = "ix_mkt_rcpt_campaign", columnList = "campaign_id"),
        @Index(name = "ix_mkt_rcpt_status", columnList = "status"),
        @Index(name = "ix_mkt_rcpt_token", columnList = "token", unique = true)})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Recipient {

    public enum Status { QUEUED, SENT, FAILED, SKIPPED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "campaign_id", nullable = false)
    private Long campaignId;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(nullable = false, length = 12)
    private String channel;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status;

    @Column(length = 200)
    private String reason;

    /** For the unsubscribe link and the email open check. */
    @Column(nullable = false, length = 40)
    private String token;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "sent_at")
    private LocalDateTime sentAt;

    @Column(name = "opened_at")
    private LocalDateTime openedAt;

    @PrePersist
    void created() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
