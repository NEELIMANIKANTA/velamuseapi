package com.vela.billing;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** One studio's own Stripe account and how its appointments are paid. */
@Entity
@Table(name = "studio_payment_settings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudioPaymentSettings {

    /** NONE: booking is free. DEPOSIT: part paid at booking. FULL: the whole price at booking. */
    public enum Mode { NONE, DEPOSIT, FULL }

    /** FIXED: depositValue dollars. PERCENT: depositValue percent of the price. */
    public enum DepositType { FIXED, PERCENT }

    @Id
    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "publishable_key", length = 200)
    private String publishableKey;

    /** Encrypted (SecretBox). */
    @Column(name = "secret_key", length = 600)
    private String secretKey;

    /** Encrypted (SecretBox). */
    @Column(name = "webhook_secret", length = 600)
    private String webhookSecret;

    @Enumerated(EnumType.STRING)
    @Column(name = "booking_mode", length = 10)
    private Mode bookingMode;

    @Enumerated(EnumType.STRING)
    @Column(name = "deposit_type", length = 10)
    private DepositType depositType;

    @Column(name = "deposit_value")
    private Double depositValue;

    /** Clients may choose to pay cash at the studio instead of paying online (null = yes). */
    @Column(name = "allow_cash")
    private Boolean allowCash;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }
}
