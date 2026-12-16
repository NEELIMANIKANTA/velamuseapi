package com.vela.school;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/**
 * A student's place at their school: start date, hours brought from another school, place on the learning roadmap,
 * and where they are in the school (active, on hold, completed or withdrawn). Nothing about a student is ever deleted:
 * finishing or leaving only changes the status, and every change is kept in {@link EnrolmentEvent}.
 */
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

    /** Null on rows from before statuses: read as ACTIVE (or WITHDRAWN when the account was off). */
    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 12)
    private EnrolmentStatus status;

    /** The course the student is on, e.g. "Cosmetology" or "Barbering". Optional. */
    @Column(name = "programme", length = 80)
    private String programme;

    /** When the student completed or left. */
    @Column(name = "finished_on")
    private LocalDate finishedOn;

    @Column(name = "status_reason", length = 300)
    private String statusReason;

    @Column(name = "status_since")
    private LocalDate statusSince;

    @Column(name = "status_by_name", length = 150)
    private String statusByName;

    /** True when finishing or leaving turned the account off, so restoring turns it back on. */
    @Column(name = "account_off_by_status")
    private Boolean accountOffByStatus;
}
