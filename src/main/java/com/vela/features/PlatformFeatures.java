package com.vela.features;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** Admin on/off switches (single row, id = 1). Null means on, so new switches start on. */
@Entity
@Table(name = "platform_features")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PlatformFeatures {

    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id;

    /** Clients find studios: nearest studio, studio list, guest browsing. */
    @Column(name = "studio_discovery")
    private Boolean studioDiscovery;

    /** Clients book visits online (staff walk-ins always work). */
    @Column(name = "booking")
    private Boolean booking;

    /** Clients rate visits and read reviews. */
    @Column(name = "reviews")
    private Boolean reviews;

    /** Students can run practice consultations with a sample client. */
    @Column(name = "practice_mode")
    private Boolean practiceMode;

    /** Students and stylists can share their portfolio outside their business. */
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
