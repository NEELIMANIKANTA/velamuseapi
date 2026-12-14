package com.vela.academy;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * An instructor's skill (mastery) grade for one student and one service, kept apart from the counts:
 * 1 Beginning, 2 Developing, 3 Competent, 4 Mastered.
 */
@Entity
@Table(name = "academy_skill_grades", indexes = @Index(name = "idx_skill_student", columnList = "student_user_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SkillGrade {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "student_user_id", nullable = false)
    private Long studentUserId;

    @Column(nullable = false, length = 80)
    private String service;

    @Column(nullable = false)
    private Integer level;

    @Column(length = 300)
    private String note;

    @Column(name = "graded_by_user_id")
    private Long gradedByUserId;

    @Column(name = "graded_by_name", length = 150)
    private String gradedByName;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
