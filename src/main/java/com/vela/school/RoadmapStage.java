package com.vela.school;

import jakarta.persistence.*;
import lombok.*;

/** One stage of a school's learning roadmap (orientation, junior classes, clinic floor ...), in order. */
@Entity
@Table(name = "school_roadmap_stage", indexes = @Index(name = "idx_stage_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RoadmapStage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(length = 300)
    private String description;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    /** Hours at which students usually reach this stage (optional; shown as "ready by hours"). */
    @Column(name = "hours_target")
    private Integer hoursTarget;
}
