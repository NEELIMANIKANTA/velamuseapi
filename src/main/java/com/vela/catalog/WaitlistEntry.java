package com.vela.catalog;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** A client waiting for a time to open up on a full day (salon's local date). */
@Entity
@Table(name = "catalog_waitlist", indexes = {
        @Index(name = "idx_waitlist_salon_date", columnList = "salon_id,wait_date"),
        @Index(name = "idx_waitlist_client", columnList = "client_user_id")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WaitlistEntry {

    /** WAITING: no opening yet. OFFERED: we told them a time opened. BOOKED / LEFT / CLOSED: done. */
    public enum Status { WAITING, OFFERED, BOOKED, LEFT, CLOSED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "client_user_id", nullable = false)
    private Long clientUserId;

    @Column(name = "client_name", length = 150)
    private String clientName;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(name = "salon_name", length = 150)
    private String salonName;

    @Column(name = "service_id", nullable = false)
    private Long serviceId;

    @Column(name = "service_name", length = 150)
    private String serviceName;

    /** null = any stylist */
    @Column(name = "stylist_id")
    private Long stylistId;

    @Column(name = "stylist_name", length = 150)
    private String stylistName;

    @Column(name = "wait_date", nullable = false)
    private LocalDate date;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    @Builder.Default
    private Status status = Status.WAITING;

    @Column(name = "offered_at")
    private LocalDateTime offeredAt;

    /** The time that opened when we last told them, e.g. 14:30. */
    @Column(name = "offered_time", length = 5)
    private String offeredTime;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public boolean isOpen() {
        return status == Status.WAITING || status == Status.OFFERED;
    }
}
