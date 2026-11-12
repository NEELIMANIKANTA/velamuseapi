package com.vela.billing;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** One person's (INDIVIDUAL) or one school's (SCHOOL) subscription. */
@Entity
@Table(name = "subscription", indexes = {
        @Index(name = "idx_sub_user", columnList = "owner_user_id"),
        @Index(name = "idx_sub_salon", columnList = "salon_id"),
        @Index(name = "idx_sub_stripe", columnList = "stripe_subscription_id")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Subscription {

    /** Mirrors Stripe's statuses; MANUAL = given by the admin (for example an invoiced school). */
    public enum Status { TRIALING, ACTIVE, PAST_DUE, UNPAID, CANCELED, INCOMPLETE, INCOMPLETE_EXPIRED, PAUSED, MANUAL }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "plan_id", nullable = false)
    private Long planId;

    @Column(name = "plan_name", length = 80)
    private String planName;

    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(nullable = false, length = 12)
    private SubscriptionPlan.Audience audience;

    @Column(name = "owner_user_id")
    private Long ownerUserId;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "seats")
    private Integer seats;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "current_period_end")
    private LocalDateTime currentPeriodEnd;

    @Column(name = "trial_end")
    private LocalDateTime trialEnd;

    @Column(name = "cancel_at_period_end")
    private Boolean cancelAtPeriodEnd;

    /** When a renewal first failed (for the grace period). */
    @Column(name = "past_due_since")
    private LocalDateTime pastDueSince;

    /** Which Stripe account bills it: null = the platform account, otherwise that studio's account. */
    @Column(name = "account_salon_id")
    private Long accountSalonId;

    @Column(name = "stripe_customer_id", length = 80)
    private String stripeCustomerId;

    @Column(name = "stripe_subscription_id", length = 80)
    private String stripeSubscriptionId;

    @Column(name = "note", length = 300)
    private String note;

    @Column(name = "created_by", length = 160)
    private String createdBy;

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
    void touch() {
        updatedAt = LocalDateTime.now();
    }
}
