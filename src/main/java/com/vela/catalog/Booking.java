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
