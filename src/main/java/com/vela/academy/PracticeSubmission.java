package com.vela.academy;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A student's practice video, waiting for (or with) an educator's grade. */
@Entity
@Table(name = "academy_practice", indexes = {
        @Index(name = "idx_practice_student", columnList = "student_user_id"),
        @Index(name = "idx_practice_salon_status", columnList = "salon_id,status")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PracticeSubmission {

    public enum Status { SUBMITTED, GRADED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The assignment this practice answers; null for free practice. */
    @Column(name = "assignment_id")
    private Long assignmentId;

    @Column(name = "student_user_id", nullable = false)
    private Long studentUserId;

    @Column(name = "student_name", length = 150)
    private String studentName;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(name = "video_id", nullable = false, length = 36)
    private String videoId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    @Builder.Default
    private Status status = Status.SUBMITTED;

    /** 1 to 5 */
    @Column(name = "grade")
    private Integer grade;

    @Column(name = "feedback", length = 1000)
    private String feedback;

    @Column(name = "graded_by_user_id")
    private Long gradedByUserId;

    @Column(name = "graded_by_name", length = 150)
    private String gradedByName;

    @Column(name = "graded_at")
    private LocalDateTime gradedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
