package com.vela.pro;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A stylist's or student's professional profile: short bio, specialties, client search and the portfolio link. */
@Entity
@Table(name = "pro_profile")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProProfile {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "bio", length = 400)
    private String bio;

    /** Specialties, separated by "|". */
    @Column(name = "specialties", length = 600)
    private String specialties;

    /** Shown in client search (stylists and managers only, and only when the business has discovery on). */
    @Column(name = "listed")
    private Boolean listed;

    /** Secret part of the portfolio share link; null when sharing is off. */
    @Column(name = "share_token", length = 40, unique = true)
    private String shareToken;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }
}
