package com.vela.home;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A client's prepaid package: the visits left for each service. */
@Entity
@Table(name = "package_purchase", indexes = {
        @Index(name = "idx_pp_client", columnList = "client_user_id"),
        @Index(name = "idx_pp_session", columnList = "stripe_session_id")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PackagePurchase {

    /** PENDING = waiting for payment; ACTIVE = can be used; USED_UP; EXPIRED; CANCELED (payment never finished). */
    public enum Status { PENDING, ACTIVE, USED_UP, EXPIRED, CANCELED }

    /** Stored as plain text (no database list of allowed values). */
    public static class StatusText extends com.vela.config.EnumText<Status> {
        public StatusText() {
            super(Status.class);
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "package_id", nullable = false)
    private Long packageId;

    @Column(name = "package_name", length = 80)
    private String packageName;

    @Column(name = "client_user_id", nullable = false)
    private Long clientUserId;

    /** The studio that sold it (null = Vela Muse, usable at every studio). */
    @Column(name = "salon_id")
    private Long salonId;

    @Convert(converter = StatusText.class)
    @Column(nullable = false, length = 10)
    private Status status;

    /** Visits per service as "serviceId:left:total,serviceId:left:total". */
    @Column(nullable = false, length = 500)
    private String credits;

    @Column(name = "amount_paid")
    private Double amountPaid;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    @Column(name = "expires_at")
    private LocalDateTime expiresAt;

    /** Given by the studio or admin without card payment (for example paid at the desk). */
    @Column(name = "manual")
    private Boolean manual;

    @Column(name = "note", length = 300)
    private String note;

    @Column(name = "stripe_session_id", length = 120)
    private String stripeSessionId;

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
