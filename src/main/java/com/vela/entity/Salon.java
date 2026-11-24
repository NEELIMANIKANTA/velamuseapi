package com.vela.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Entity
@Table(name = "salons")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Salon {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "salon_id")
    private Long salonId;

    @Column(nullable = false, length = 150)
    private String name;

    @Column(name = "salon_type", length = 30)
    @Builder.Default
    private String salonType = "SALON"; // SALON, ACADEMY, HYBRID

    /** IANA time zone of the salon, e.g. America/New_York. Used to decide what "today" means for the salon. */
    @Column(name = "time_zone", length = 40)
    @Builder.Default
    private String timeZone = com.vela.config.UsTimeZones.DEFAULT;

    @Column(length = 255)
    private String address;

    @Column(length = 30)
    private String phone;

    /** Studio photo shown to clients: "/catalog/images/{id}" (relative to /api/v1) or an https link. */
    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "latitude")
    private Double latitude;

    @Column(name = "longitude")
    private Double longitude;

    @Column(name = "is_active")
    @Builder.Default
    private boolean active = true;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = LocalDateTime.now();
        }
    }
}
