package com.vela.notify;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** One message in a person's in-app inbox (booking changes, reminders, grades, approvals). */
@Entity
@Table(name = "user_notifications", indexes = {
        @Index(name = "idx_notification_user_created", columnList = "user_id,created_at")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** BOOKING, REMINDER, WAITLIST, REBOOK, PRACTICE, CONSULTATION, LEAVE */
    @Column(nullable = false, length = 30)
    private String kind;

    @Column(nullable = false, length = 120)
    private String title;

    @Column(length = 500)
    private String body;

    /** Where tapping it goes in the app: bookings, book, practice, consultations, leave. */
    @Column(length = 60)
    private String link;

    /** Optional picture (admin messages): a "/catalog/images/{id}" link, relative to /api/v1. */
    @Column(name = "image_url", length = 200)
    private String imageUrl;

    /** The school or salon it's about, so people in several schools see where it came from. */
    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "read_at")
    private LocalDateTime readAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
