package com.vela.school;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** A student's start date, hours brought from another school, and place on the learning roadmap. */
@Entity
@Table(name = "school_student_progress")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudentProgress {

    @Id
    @Column(name = "student_user_id")
    private Long studentUserId;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "start_date")
    private LocalDate startDate;

    /** Hours from before (another school), in minutes. */
    @Column(name = "transfer_minutes", nullable = false)
    private int transferMinutes;

    @Column(name = "stage_id")
    private Long stageId;

    @Column(name = "stage_since")
    private LocalDate stageSince;

    @Column(name = "stage_set_by_name", length = 150)
    private String stageSetByName;

    @Column(name = "updated_at")
    private Instant updatedAt;
}
