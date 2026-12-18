package com.vela.market;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** Someone who publishes courses and offers education services. They apply, then the Admin approves. */
@Entity
@Table(name = "market_educators")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Educator {
    public enum Status { APPLIED, APPROVED, DECLINED, SUSPENDED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, unique = true)
    private Long userId;

    @Column(name = "display_name", nullable = false, length = 120)
    private String displayName;

    @Column(length = 160)
    private String headline;

    @Column(length = 2000)
    private String bio;

    @Column(length = 400)
    private String specialties;

    @Column(length = 300)
    private String website;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Status status;

    @Column(name = "review_note", length = 500)
    private String reviewNote;

    @Column(name = "answered_by_name", length = 120)
    private String answeredByName;

    @Column(name = "answered_at")
    private LocalDateTime answeredAt;

    /** Stripe Connect (Express) account that receives the educator's share of each sale. */
    @Column(name = "stripe_account_id", length = 60)
    private String stripeAccountId;

    /** Stripe says the account can take card payments and receive payouts. */
    @Column(name = "payouts_ready")
    private Boolean payoutsReady;

    /** The platform's cut for this educator, overriding the default (percent). */
    @Column(name = "fee_percent")
    private Integer feePercent;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
