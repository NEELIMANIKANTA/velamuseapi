package com.vela.market;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A marketplace course a school or salon added to its Academy, ready to assign. */
@Entity
@Table(name = "market_school_courses")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SchoolCourse {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(name = "course_id", nullable = false)
    private Long courseId;

    @Column(name = "added_by_name", length = 120)
    private String addedByName;

    @Column(name = "added_at")
    private LocalDateTime addedAt;

    @PrePersist
    void onCreate() {
        if (addedAt == null) addedAt = LocalDateTime.now();
    }
}
