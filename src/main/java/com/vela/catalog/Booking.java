package com.vela.catalog;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/** A client appointment. Date and start time are the salon's local time (its time zone). */
@Entity
@Table(name = "catalog_bookings", indexes = {
        @Index(name = "idx_booking_salon_date", columnList = "salon_id,booking_date"),
        @Index(name = "idx_booking_client", columnList = "client_user_id"),
        @Index(name = "idx_booking_stylist_date", columnList = "stylist_id,booking_date")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Booking {

    public enum Status { CONFIRMED, IN_PROGRESS, COMPLETED, CANCELLED }

    @Id
    @Column(length = 32)
    private String id;

    @Column(name = "service_id", nullable = false)
    private Long serviceId;

    @Column(name = "service_name", nullable = false, length = 150)
    private String serviceName;

    @Column(nullable = false)
    private Double price;

    @Column(name = "duration_minutes", nullable = false)
    private Integer durationMinutes;

    /** null for a walk-in booked by staff without an account */
    @Column(name = "client_user_id")
    private Long clientUserId;

    @Column(name = "client_name", nullable = false, length = 150)
    private String clientName;

    @Column(name = "client_phone", length = 30)
    private String clientPhone;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "salon_name", length = 150)
    private String salonName;

    @Column(name = "stylist_id")
    private Long stylistId;

    @Column(name = "stylist_name", length = 150)
    private String stylistName;

    @Column(name = "booking_date", nullable = false)
    private LocalDate bookingDate;

    @Column(name = "start_time", nullable = false)
    private LocalTime startTime;

    @Column(length = 500)
    private String notes;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    @Builder.Default
    private Status status = Status.CONFIRMED;

    @Column(name = "created_by_user_id")
    private Long createdByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /** Client didn't come. Stored beside the status (CANCELLED) so existing enum columns stay unchanged. */
    @Column(name = "no_show")
    private Boolean noShow;

    /** Client cancelled inside the salon's cancellation window. */
    @Column(name = "late_cancel")
    private Boolean lateCancel;

    @Column(name = "cancelled_at")
    private LocalDateTime cancelledAt;

    @Column(name = "cancelled_by_user_id")
    private Long cancelledByUserId;

    /** Reminder messages already sent (so the reminder job never repeats one). */
    @Column(name = "reminder_day_sent_at")
    private LocalDateTime reminderDaySentAt;

    @Column(name = "reminder_soon_sent_at")
    private LocalDateTime reminderSoonSentAt;

    /** "Time to rebook" message sent after this completed visit. */
    @Column(name = "rebook_nudge_sent_at")
    private LocalDateTime rebookNudgeSentAt;

    public boolean isNoShow() {
        return Boolean.TRUE.equals(noShow);
    }

    public boolean isLateCancel() {
        return Boolean.TRUE.equals(lateCancel);
    }

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
