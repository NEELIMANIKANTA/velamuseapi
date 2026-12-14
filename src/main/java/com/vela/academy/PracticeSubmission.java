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

    /** The practice video; null when the student sent photos instead. */
    @Column(name = "video_id", length = 36)
    private String videoId;

    /** Practice photos: academy_videos ids of kind PHOTO, comma separated. */
    @Column(name = "photo_ids", length = 300)
    private String photoIds;

    /** What was practised, from the school's activity list (e.g. "Roller set"). */
    @Column(name = "activity", length = 80)
    private String activity;

    public java.util.List<String> photoIdList() {
        if (photoIds == null || photoIds.isBlank()) return java.util.List.of();
        return java.util.Arrays.stream(photoIds.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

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
