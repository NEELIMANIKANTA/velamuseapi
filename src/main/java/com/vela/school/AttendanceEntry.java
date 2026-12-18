package com.vela.school;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Time a student spent at school: a clock-in, a scheduled class day, a missed day added later, or hours staff added. */
@Entity
@Table(name = "school_attendance", indexes = {
        @Index(name = "idx_att_student_day", columnList = "student_user_id,work_day"),
        @Index(name = "idx_att_salon_status", columnList = "salon_id,status")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AttendanceEntry {

    public enum Source { CLOCK, SCHEDULE, MISSED, STAFF }

    /** OPEN: clocked in now. PENDING: waits for an instructor. CONFIRMED counts toward the hours. */
    public enum Status { OPEN, PENDING, CONFIRMED, REJECTED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(name = "student_user_id", nullable = false)
    private Long studentUserId;

    @Column(name = "student_name", length = 150)
    private String studentName;

    @Column(name = "work_day", nullable = false)
    private LocalDate day;

    /** Salon wall-clock times (null for a scheduled class day). */
    @Column(name = "start_at")
    private LocalDateTime startAt;

    @Column(name = "end_at")
    private LocalDateTime endAt;

    @Column(name = "duration_min", nullable = false)
    private int minutes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Source source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status;

    @Column(length = 300)
    private String note;

    /** Clocked out by the system after the daily limit. */
    @Column(name = "auto_closed", nullable = false)
    private boolean autoClosed;

    @Column(name = "added_by_user_id")
    private Long addedByUserId;

    @Column(name = "added_by_name", length = 150)
    private String addedByName;

    @Column(name = "confirmed_by_user_id")
    private Long confirmedByUserId;

    @Column(name = "confirmed_by_name", length = 150)
    private String confirmedByName;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "reject_reason", length = 300)
    private String rejectReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** Hours at a partner salon on placement (they still count toward this school's total). */
    @Column(name = "placement_id")
    private Long placementId;

    /** The salon's name, shown as "at [salon]". */
    @Column(name = "place_name", length = 150)
    private String placeName;
}
