package com.vela.market;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** Someone taking a course, by themselves (SELF) or given by their school (ASSIGNED). Tracks the steps done. */
@Entity
@Table(name = "market_enrolments")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CourseEnrolment {
    public enum Source { SELF, ASSIGNED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "course_id", nullable = false)
    private Long courseId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "salon_id")
    private Long salonId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Source source;

    @Column(name = "assigned_by_user_id")
    private Long assignedByUserId;

    @Column(name = "assigned_by_name", length = 120)
    private String assignedByName;

    @Column(name = "due_date")
    private java.time.LocalDate dueDate;

    /** Comma-separated ids of the steps marked done. */
    @Column(name = "done_step_ids", length = 1000)
    private String doneStepIds;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    @Column(name = "last_opened_at")
    private LocalDateTime lastOpenedAt;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public java.util.Set<Long> doneSet() {
        java.util.Set<Long> s = new java.util.LinkedHashSet<>();
        if (doneStepIds == null || doneStepIds.isBlank()) return s;
        for (String x : doneStepIds.split(",")) {
            try {
                s.add(Long.valueOf(x.trim()));
            } catch (NumberFormatException ignored) {
                // skip
            }
        }
        return s;
    }
}
