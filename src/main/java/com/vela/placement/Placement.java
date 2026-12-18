package com.vela.placement;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

/**
 * A student of a school working at a partner salon for a while, on set days and hours, with a mentor there. It is a
 * link, not a membership: the student stays a member of their school only, and their hours at the salon count toward
 * the school's total (marked with the salon's name). Ending it keeps the row and its history.
 */
@Entity
@Table(name = "placements", indexes = {
        @Index(name = "idx_placement_school", columnList = "school_id"),
        @Index(name = "idx_placement_salon", columnList = "salon_id"),
        @Index(name = "idx_placement_student", columnList = "student_user_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Placement {

    /** PROPOSED: waits for the salon. ACTIVE: accepted (upcoming, running or finished by its dates). */
    public enum Status { PROPOSED, ACTIVE, DECLINED, ENDED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "school_id", nullable = false)
    private Long schoolId;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(name = "student_user_id", nullable = false)
    private Long studentUserId;

    @Column(name = "student_name", length = 150)
    private String studentName;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    /** Weekdays, e.g. "MONDAY,WEDNESDAY". */
    @Column(nullable = false, length = 80)
    private String days;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    @Column(name = "end_time", nullable = false)
    private LocalTime endTime;

    @Column(length = 300)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status;

    @Column(name = "mentor_user_id")
    private Long mentorUserId;

    @Column(name = "mentor_name", length = 150)
    private String mentorName;

    @Column(name = "proposed_by_user_id")
    private Long proposedByUserId;

    @Column(name = "proposed_by_name", length = 150)
    private String proposedByName;

    @Column(name = "proposed_at")
    private Instant proposedAt;

    @Column(name = "answered_by_name", length = 150)
    private String answeredByName;

    @Column(name = "answered_at")
    private Instant answeredAt;

    @Column(name = "decline_reason", length = 300)
    private String declineReason;

    @Column(name = "ended_by_name", length = 150)
    private String endedByName;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "end_reason", length = 300)
    private String endReason;
}
