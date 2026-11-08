package com.vela.leave;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A student's assigned stylist (mentor), set by the salon manager. */
@Entity
@Table(name = "student_mentors")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudentMentor {

    @Id
    @Column(name = "student_user_id")
    private Long studentUserId;

    @Column(name = "mentor_user_id", nullable = false)
    private Long mentorUserId;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "assigned_by_name", length = 150)
    private String assignedByName;

    @Column(name = "assigned_at")
    private LocalDateTime assignedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        assignedAt = LocalDateTime.now();
    }
}
