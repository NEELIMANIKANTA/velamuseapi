package com.vela.academy;

import jakarta.persistence.*;
import lombok.*;

/**
 * One item in a school's practice activity list (e.g. "Roller set"). Students pick one when they send practice,
 * and it is also the service list for practical tracking, with an optional goal.
 */
@Entity
@Table(name = "academy_activities", indexes = @Index(name = "idx_activity_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PracticeActivity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder;

    /** Practical goal: how many of this service a student should complete (null = no goal). */
    @Column(name = "goal")
    private Integer goal;
}
