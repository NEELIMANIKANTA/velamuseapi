package com.vela.catalog;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** A client's rating of a service, only after a completed booking (one per booking). */
@Entity
@Table(name = "catalog_reviews",
        uniqueConstraints = @UniqueConstraint(name = "uk_review_booking", columnNames = "booking_id"),
        indexes = @Index(name = "idx_review_service", columnList = "service_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ServiceReview {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "service_id", nullable = false)
    private Long serviceId;

    @Column(name = "service_name", length = 150)
    private String serviceName;

    @Column(name = "booking_id", nullable = false, length = 32)
    private String bookingId;

    @Column(name = "client_user_id", nullable = false)
    private Long clientUserId;

    @Column(name = "client_name", length = 150)
    private String clientName;

    /** 1 to 5 */
    @Column(nullable = false)
    private Integer rating;

    @Column(name = "review_text", length = 1000)
    private String text;

    @Column(name = "service_date")
    private LocalDate serviceDate;

    @Column(name = "stylist_name", length = 150)
    private String stylistName;

    @Column(name = "salon_name", length = 150)
    private String salonName;

    @Column(name = "helpful_votes", nullable = false)
    @Builder.Default
    private Integer helpfulVotes = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
