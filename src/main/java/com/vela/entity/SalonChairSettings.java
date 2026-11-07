package com.vela.entity;

import jakarta.persistence.*;
import lombok.*;

/** Number of chairs configured for a salon. salonId 0 = no salon assigned. */
@Entity
@Table(name = "salon_chair_settings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SalonChairSettings {

    @Id
    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "chair_count", nullable = false)
    private Integer chairCount;
}
