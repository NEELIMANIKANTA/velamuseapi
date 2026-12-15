package com.vela.features;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * One business's own on/off switches. Null means on, so a switch only turns something off when the
 * business chose that. A feature works at a business only when the admin's platform switch is on too.
 */
@Entity
@Table(name = "salon_features")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SalonFeatures {

    @Id
    @Column(name = "salon_id")
    private Long salonId;

    /** Clients book this business online (staff walk-ins always work). */
    @Column(name = "booking")
    private Boolean booking;

    /** This business shows in the studio list and its professionals in client search. */
    @Column(name = "discovery")
    private Boolean discovery;

    /** Clients rate visits here and read the reviews. */
    @Column(name = "reviews")
    private Boolean reviews;

    /** Students and stylists here can practise consultations with sample clients. */
    @Column(name = "practice_mode")
    private Boolean practiceMode;

    /** Students and stylists here can share their portfolio outside the business. */
    @Column(name = "portfolios")
    private Boolean portfolios;

    /** Marketing to clients: campaigns and automatic messages by app, email, text or WhatsApp. */
    @Column(name = "marketing")
    private Boolean marketing;

    @Column(name = "updated_by", length = 160)
    private String updatedBy;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }
}
