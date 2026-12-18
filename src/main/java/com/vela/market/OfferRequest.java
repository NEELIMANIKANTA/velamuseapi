package com.vela.market;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** Someone asking an educator about one of their services. */
@Entity
@Table(name = "market_offer_requests")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OfferRequest {
    public enum Status { NEW, ANSWERED, CLOSED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "offer_id", nullable = false)
    private Long offerId;

    @Column(name = "educator_id", nullable = false)
    private Long educatorId;

    @Column(name = "from_user_id", nullable = false)
    private Long fromUserId;

    @Column(name = "from_name", length = 120)
    private String fromName;

    @Column(name = "from_business", length = 160)
    private String fromBusiness;

    @Column(length = 2000)
    private String message;

    /** How to reach them (email or phone). */
    @Column(length = 160)
    private String contact;

    @Column(name = "preferred_date", length = 60)
    private String preferredDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status;

    @Column(length = 2000)
    private String reply;

    @Column(name = "answered_at")
    private LocalDateTime answeredAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
