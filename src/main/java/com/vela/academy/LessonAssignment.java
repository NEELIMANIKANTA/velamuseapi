package com.vela.academy;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** A lesson given to one student, with due date and watch progress. */
@Entity
@Table(name = "academy_assignments",
        uniqueConstraints = @UniqueConstraint(name = "uk_assignment_lesson_student", columnNames = {"lesson_id", "student_user_id"}),
        indexes = @Index(name = "idx_assignment_student", columnList = "student_user_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LessonAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "lesson_id", nullable = false)
    private Long lessonId;

    @Column(name = "student_user_id", nullable = false)
    private Long studentUserId;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "assigned_by_user_id", nullable = false)
    private Long assignedByUserId;

    @Column(name = "assigned_by_name", length = 150)
    private String assignedByName;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "require_practice", nullable = false)
    @Builder.Default
    private Boolean requirePractice = false;

    @Column(name = "watched_seconds", nullable = false)
    @Builder.Default
    private Integer watchedSeconds = 0;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
