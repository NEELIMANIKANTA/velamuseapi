package com.vela.academy;

import jakarta.persistence.*;
import lombok.*;

/** One student in one class. A student can be in several classes. */
@Entity
@Table(name = "academy_class_members",
        uniqueConstraints = @UniqueConstraint(name = "uk_class_member", columnNames = {"class_id", "student_user_id"}),
        indexes = @Index(name = "idx_class_member_student", columnList = "student_user_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudentClassMember {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "class_id", nullable = false)
    private Long classId;

    @Column(name = "student_user_id", nullable = false)
    private Long studentUserId;
}
