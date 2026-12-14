package com.vela.messaging;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** An announcement or reminder a business sends to its people, now or at a set time. */
@Entity
@Table(name = "business_message", indexes = @Index(name = "ix_bmsg_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BusinessMessage {

    /** EVERYONE: staff, students and clients. STAFF: managers and stylists (instructors). CLASS: one class's students. */
    public enum Audience { EVERYONE, STAFF, STUDENTS, CLASS, CLIENTS }

    public enum Status { SCHEDULED, SENT, CANCELLED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(name = "sender_user_id", nullable = false)
    private Long senderUserId;

    @Column(name = "sender_name", length = 160)
    private String senderName;

    @Enumerated(EnumType.STRING)
    @Column(length = 10, nullable = false)
    private Audience audience;

    @Column(name = "class_id")
    private Long classId;

    @Column(name = "class_name", length = 120)
    private String className;

    @Column(length = 120, nullable = false)
    private String title;

    @Column(length = 1000)
    private String body;

    /** Also email staff and students (clients get the app notification only). */
    @Column(name = "by_email")
    private Boolean byEmail;

    /** When to send, in UTC; null = straight away. */
    @Column(name = "send_at_utc")
    private LocalDateTime sendAtUtc;

    @Enumerated(EnumType.STRING)
    @Column(length = 10, nullable = false)
    private Status status;

    @Column(name = "sent_at_utc")
    private LocalDateTime sentAtUtc;

    @Column(name = "recipients")
    private Integer recipients;

    @Column(name = "emails")
    private Integer emails;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void created() {
        createdAt = LocalDateTime.now();
    }
}
