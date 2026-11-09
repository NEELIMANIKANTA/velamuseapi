package com.vela.catalog;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A bookable salon service with price and duration. salonId null = offered at every salon. */
@Entity
@Table(name = "catalog_services", indexes = @Index(name = "idx_service_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ServiceOffering {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(nullable = false, length = 80)
    private String category;

    @Column(length = 1000)
    private String description;

    /** US dollars */
    @Column(nullable = false)
    private Double price;

    @Column(name = "discount_price")
    private Double discountPrice;

    @Column(name = "duration_minutes", nullable = false)
    private Integer durationMinutes;

    /** Women, Men, Unisex, Kids */
    @Column(name = "target_audience", nullable = false, length = 20)
    @Builder.Default
    private String targetAudience = "Unisex";

    @Column(name = "salon_id")
    private Long salonId;

    /** Set when only this stylist performs it (a personal specialty). */
    @Column(name = "stylist_id")
    private Long stylistId;

    @Column(name = "stylist_name", length = 150)
    private String stylistName;

    @Column(name = "created_by_role", length = 30)
    private String createdByRole;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(nullable = false)
    @Builder.Default
    private Boolean active = true;

    @Column(nullable = false)
    @Builder.Default
    private Boolean popular = false;

    @Column(nullable = false)
    @Builder.Default
    private Boolean featured = false;

    /** Comma-separated */
    @Column(length = 300)
    private String tags;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** Weeks after a visit when the client is reminded to rebook this service (null = no reminder). */
    @Column(name = "rebook_weeks")
    private Integer rebookWeeks;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
