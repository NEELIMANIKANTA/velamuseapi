package com.vela.billing;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A plan the admin offers. Prices change by creating a new Stripe price; current subscribers keep theirs. */
@Entity
@Table(name = "subscription_plan")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SubscriptionPlan {

    /**
     * INDIVIDUAL: a stylist pays. SCHOOL: a school or salon pays for its instructors and students.
     * CLIENT: an optional client membership (platform-wide, or a studio's own when salonId is set).
     */
    public enum Audience { INDIVIDUAL, SCHOOL, CLIENT }

    /** Stored as plain text (no database list of allowed values). */
    public static class AudienceText extends com.vela.config.EnumText<Audience> {
        public AudienceText() {
            super(Audience.class);
        }
    }

    public enum Interval { MONTH, YEAR }

    /** FLAT: one price, up to seatLimit people. PER_SEAT: price per person. */
    public enum SeatPricing { FLAT, PER_SEAT }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(length = 400)
    private String description;

    @Convert(converter = AudienceText.class)
    @Column(nullable = false, length = 12)
    private Audience audience;

    /** In cents. */
    @Column(name = "price_cents", nullable = false)
    private Long priceCents;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "billing_interval", nullable = false, length = 6)
    private Interval interval;

    @Column(name = "trial_days")
    private Integer trialDays;

    @Enumerated(EnumType.STRING)
    @Column(name = "seat_pricing", length = 10)
    private SeatPricing seatPricing;

    /** FLAT school plans: how many instructors and students it covers (null = no limit). */
    @Column(name = "seat_limit")
    private Integer seatLimit;

    /** Comma-separated feature codes (see BillingService.FEATURES). */
    @Column(name = "features", length = 400)
    private String features;

    @Column(name = "active")
    private Boolean active;

    @Column(name = "sort_order")
    private Integer sortOrder;

    /** CLIENT plans only: the studio that sells it (paid into that studio's Stripe). Null = platform plan. */
    @Column(name = "salon_id")
    private Long salonId;

    /** CLIENT perks: percent off services booked (0-100). */
    @Column(name = "discount_percent")
    private Integer discountPercent;

    /** CLIENT perks: no deposit or prepayment when booking. */
    @Column(name = "waive_deposit")
    private Boolean waiveDeposit;

    /** CLIENT perks: extra days members can book ahead. */
    @Column(name = "book_ahead_days")
    private Integer bookAheadDays;

    /** CLIENT perks shown as text, one per line (for example "Free blowout every month"). */
    @Column(name = "perks_text", length = 1000)
    private String perksText;

    @Column(name = "stripe_product_id", length = 80)
    private String stripeProductId;

    @Column(name = "stripe_price_id", length = 80)
    private String stripePriceId;

    /** What the current Stripe price was made for ("1999|usd|MONTH|PER_SEAT"); a change means a new price. */
    @Column(name = "stripe_price_key", length = 80)
    private String stripePriceKey;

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
