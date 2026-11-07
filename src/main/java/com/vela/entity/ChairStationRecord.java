package com.vela.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** Live state of one chair in a salon. salonId 0 = no salon assigned. Full state is JSON in payload. */
@Entity
@Table(name = "chair_stations", uniqueConstraints =
        @UniqueConstraint(name = "uk_chair_salon_number", columnNames = {"salon_id", "chair_number"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ChairStationRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(name = "chair_number", nullable = false)
    private Integer chairNumber;

    @Lob
    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    public void touch() {
        updatedAt = LocalDateTime.now();
    }
}
