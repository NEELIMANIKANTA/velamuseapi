package com.vela.market;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A course bought (or given by the Admin) for one person, or for a whole school or salon when salonId is set. */
@Entity
@Table(name = "market_purchases")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CoursePurchase {
    /** PENDING: at Stripe. PAID: bought. GIVEN: added by the Admin without payment. */
    public enum Status { PENDING, PAID, GIVEN, CANCELED, REFUNDED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "course_id", nullable = false)
    private Long courseId;

    @Column(name = "course_title", length = 150)
    private String courseTitle;

    @Column(name = "educator_id")
    private Long educatorId;

    @Column(name = "buyer_user_id", nullable = false)
    private Long buyerUserId;

    @Column(name = "buyer_name", length = 120)
    private String buyerName;

    /** Set when bought for a school or salon: everyone there can open it. */
    @Column(name = "salon_id")
    private Long salonId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status;

    private Double amount;

    @Column(name = "platform_fee")
    private Double platformFee;

    @Column(name = "educator_share")
    private Double educatorShare;

    /** The educator's Stripe account their share went to, or null. */
    @Column(name = "paid_to_account", length = 60)
    private String paidToAccount;

    @Column(name = "stripe_session_id", length = 120)
    private String stripeSessionId;

    @Column(name = "payment_intent_id", length = 80)
    private String paymentIntentId;

    @Column(length = 300)
    private String note;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    @Column(name = "refunded_at")
    private LocalDateTime refundedAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
