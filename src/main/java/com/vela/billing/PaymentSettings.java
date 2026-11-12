package com.vela.billing;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** Platform payment settings (single row, id = 1): the Stripe account that receives subscriptions. */
@Entity
@Table(name = "payment_settings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentSettings {

    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id;

    @Column(name = "publishable_key", length = 200)
    private String publishableKey;

    /** Encrypted (SecretBox). */
    @Column(name = "secret_key", length = 600)
    private String secretKey;

    /** Encrypted (SecretBox). */
    @Column(name = "webhook_secret", length = 600)
    private String webhookSecret;

    /** Off until the admin turns it on: then stylists and students need an active plan. */
    @Column(name = "subscriptions_required")
    private Boolean subscriptionsRequired;

    /** Days a failed renewal keeps access before it stops. */
    @Column(name = "grace_days")
    private Integer graceDays;

    @Column(name = "currency", length = 3)
    private String currency;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }
}
