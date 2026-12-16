package com.vela.school;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.time.LocalDate;

/** One change to a student's place at a school: who changed it, when, from what to what and why. Never edited or deleted. */
@Entity
@Table(name = "school_enrolment_events", indexes = @Index(name = "idx_enrolment_events_student", columnList = "student_user_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EnrolmentEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "student_user_id", nullable = false)
    private Long studentUserId;

    @Column(name = "salon_id")
    private Long salonId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 12)
    private EnrolmentStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", length = 12, nullable = false)
    private EnrolmentStatus toStatus;

    /** The finish date given for COMPLETED or WITHDRAWN. */
    @Column(name = "effective_on")
    private LocalDate effectiveOn;

    @Column(name = "reason", length = 300)
    private String reason;

    @Column(name = "by_user_id")
    private Long byUserId;

    @Column(name = "by_name", length = 150)
    private String byName;

    @Column(name = "changed_at", nullable = false)
    private Instant at;
}
