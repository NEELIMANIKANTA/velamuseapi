package com.vela.floor;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * A countdown on the floor, like "Colour check" in 30 minutes. It belongs to the person doing the
 * service (the owner); an instructor can set one for a student. The owner (and whoever set it) gets a
 * reminder a few minutes before, if asked, and when time is up.
 */
@Entity
@Table(name = "floor_timer", indexes = {
        @Index(name = "idx_timer_salon", columnList = "salon_id, status"),
        @Index(name = "idx_timer_owner", columnList = "owner_user_id"),
        @Index(name = "idx_timer_creator", columnList = "created_by_user_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FloorTimer {

    /** RUNNING counts down; PAUSED keeps the time left; RANG means time is up; CLEARED is gone from lists. */
    public enum Status { RUNNING, PAUSED, RANG, CLEARED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(name = "owner_user_id", nullable = false)
    private Long ownerUserId;

    @Column(name = "owner_name", length = 150)
    private String ownerName;

    @Column(name = "created_by_user_id", nullable = false)
    private Long createdByUserId;

    @Column(name = "created_by_name", length = 150)
    private String createdByName;

    @Column(nullable = false, length = 60)
    private String label;

    @Column(length = 20)
    private String station;

    /** The length it was set to (changes when time is added or taken off). */
    @Column(name = "duration_seconds", nullable = false)
    private int durationSeconds;

    /** When a RUNNING timer ends. */
    @Column(name = "ends_at")
    private Instant endsAt;

    /** Time left on a PAUSED timer. */
    @Column(name = "remaining_seconds")
    private Integer remainingSeconds;

    /** Remind this many minutes before the end (0: only when time is up). */
    @Column(name = "warn_minutes", nullable = false)
    private int warnMinutes;

    @Column(name = "warn_sent", nullable = false)
    private boolean warnSent;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    @Builder.Default
    private Status status = Status.RUNNING;

    @Column(name = "rang_at")
    private Instant rangAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
