package com.vela.school;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/** A school's attendance rules: required hours (they differ by state), how hours count, and the daily limit. */
@Entity
@Table(name = "school_settings")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SchoolSettings {

    /** CLOCK: students clock in and out. SCHEDULE: a day counts the hours on the class schedule. */
    public enum CountBy { CLOCK, SCHEDULE }

    @Id
    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "required_hours", nullable = false)
    private int requiredHours;

    @Enumerated(EnumType.STRING)
    @Column(name = "count_by", nullable = false, length = 10)
    private CountBy countBy;

    @Column(name = "max_hours_per_day", nullable = false)
    private int maxHoursPerDay;

    /** The planned hours a week, used for the graduation date until a student has a few weeks of hours. */
    @Column(name = "weekly_target_hours", nullable = false)
    private int weeklyTargetHours;

    /** How many days back a student may add a missed day. */
    @Column(name = "backfill_days", nullable = false)
    private int backfillDays;

    /** Class hours by weekday, e.g. "MON=6,TUE=6,WED=6,THU=6,FRI=6,SAT=0,SUN=0" (SCHEDULE). */
    @Column(name = "schedule_hours", length = 120)
    private String scheduleHours;

    /** What the school calls its course, e.g. "Programme", "Internship" or "Apprenticeship". Null: "Programme". */
    @Column(name = "programme_word", length = 40)
    private String programmeWord;

    /** What the school calls finishing: "Completed" or "Graduated". Null: "Completed". */
    @Column(name = "finish_word", length = 20)
    private String finishWord;

    /** Instructors see only the students they mentor (off by default: everyone sees every student). */
    @Column(name = "own_students_only")
    private Boolean ownStudentsOnly;

    public boolean isOwnStudentsOnly() {
        return Boolean.TRUE.equals(ownStudentsOnly);
    }

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "updated_by_name", length = 150)
    private String updatedByName;
}
