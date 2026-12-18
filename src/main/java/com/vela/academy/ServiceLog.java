package com.vela.academy;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One practical service a student did (e.g. 1 women's haircut on a mannequin). Counted toward the
 * school's goals once CONFIRMED. Instructors' entries, graded practice and signed real-client
 * consultations are confirmed at once; a student's own entry waits for an instructor.
 */
@Entity
@Table(name = "academy_service_log", indexes = {
        @Index(name = "idx_svclog_student", columnList = "student_user_id"),
        @Index(name = "idx_svclog_salon", columnList = "salon_id"),
        @Index(name = "idx_svclog_source", columnList = "source, source_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ServiceLog {

    /** Where the service was done. */
    public enum Setting { MANNEQUIN, MOCK, CLIENT }

    /** How the entry was made. */
    public enum Source { MANUAL, PRACTICE, CONSULTATION }

    public enum Status { PENDING, CONFIRMED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "student_user_id", nullable = false)
    private Long studentUserId;

    @Column(name = "student_name", length = 150)
    private String studentName;

    @Column(nullable = false, length = 80)
    private String service;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Setting setting;

    @Column(name = "performed_on", nullable = false)
    private LocalDate performedOn;

    @Column(nullable = false)
    @Builder.Default
    private Integer quantity = 1;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 14)
    private Source source;

    /** Consultation id or practice id the entry came from. */
    @Column(name = "source_id", length = 64)
    private String sourceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status;

    @Column(length = 300)
    private String note;

    @Column(name = "added_by_user_id")
    private Long addedByUserId;

    @Column(name = "added_by_name", length = 150)
    private String addedByName;

    @Column(name = "confirmed_by_user_id")
    private Long confirmedByUserId;

    @Column(name = "confirmed_by_name", length = 150)
    private String confirmedByName;

    @Column(name = "confirmed_at")
    private LocalDateTime confirmedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
    /** Done at a partner salon on placement: the salon confirms it. */
    @Column(name = "placement_id")
    private Long placementId;

    @Column(name = "place_name", length = 150)
    private String placeName;
}
