package com.vela.catalog;

import jakarta.persistence.*;
import lombok.*;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.Map;

/**
 * A salon's opening hours (per weekday, in the salon's time zone) and its rules for students.
 * Managed by the salon manager. Chair count lives in {@code SalonChairSettings}.
 */
@Entity
@Table(name = "catalog_salon_schedule")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SalonSchedule {

    public static final LocalTime DEFAULT_OPEN = LocalTime.of(9, 0);
    public static final LocalTime DEFAULT_CLOSE = LocalTime.of(19, 0);
    public static final int DEFAULT_STUDENT_DAILY_LIMIT = 3;

    @Id
    @Column(name = "salon_id")
    private Long salonId;

    /**
     * "MON=09:00-19:00;TUE=09:00-19:00;...;SUN=CLOSED". Missing days use the default hours.
     */
    @Column(name = "weekly_hours", length = 300)
    private String weeklyHours;

    /** How many new consultations one student may start per day (salon time). */
    @Column(name = "student_daily_limit")
    private Integer studentDailyLimit;

    /** Hours before a visit inside which a client cancellation counts as late (null = 24). */
    @Column(name = "cancel_window_hours")
    private Integer cancelWindowHours;

    @Column(name = "updated_by_name", length = 150)
    private String updatedByName;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }

    /** Opening hours per weekday; a missing value means closed. */
    public record Hours(LocalTime open, LocalTime close) {}

    public static Map<DayOfWeek, Hours> parse(String weeklyHours) {
        Map<DayOfWeek, Hours> out = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : DayOfWeek.values()) out.put(d, new Hours(DEFAULT_OPEN, DEFAULT_CLOSE));
        if (weeklyHours == null || weeklyHours.isBlank()) return out;
        for (String part : weeklyHours.split(";")) {
            String[] kv = part.trim().split("=");
            if (kv.length != 2) continue;
            DayOfWeek day = dayOf(kv[0].trim());
            if (day == null) continue;
            String v = kv[1].trim().toUpperCase();
            if (v.equals("CLOSED")) {
                out.put(day, null);
                continue;
            }
            String[] t = v.split("-");
            try {
                out.put(day, new Hours(LocalTime.parse(t[0].trim()), LocalTime.parse(t[1].trim())));
            } catch (Exception ignored) {
                // keep the default for a malformed entry
            }
        }
        return out;
    }

    public static String format(Map<DayOfWeek, Hours> hours) {
        StringBuilder sb = new StringBuilder();
        for (DayOfWeek d : DayOfWeek.values()) {
            if (!sb.isEmpty()) sb.append(';');
            Hours h = hours.get(d);
            sb.append(d.name(), 0, 3).append('=').append(h == null ? "CLOSED" : h.open() + "-" + h.close());
        }
        return sb.toString();
    }

    public static DayOfWeek dayOf(String code) {
        if (code == null || code.length() < 3) return null;
        String c = code.substring(0, 3).toUpperCase();
        for (DayOfWeek d : DayOfWeek.values()) if (d.name().startsWith(c)) return d;
        return null;
    }
}
