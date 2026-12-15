package com.vela.marketing;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * A message from a business to a group of its clients. One-off campaigns are written and sent (or scheduled) by
 * the business; automatic messages (automationId set) collect their sends here too, so they have the same numbers.
 */
@Entity
@Table(name = "marketing_campaign", indexes = @Index(name = "ix_mkt_campaign_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Campaign {

    public enum Status { DRAFT, SCHEDULED, SENDING, SENT, CANCELLED, AUTOMATIC }

    /** Who gets it: everyone who visited, people who haven't been back, recent visitors, a service, birthdays, new clients. */
    public enum Audience { ALL_CLIENTS, LAPSED, RECENT, SERVICE, BIRTHDAY_MONTH, NEW_CLIENTS }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(nullable = false, length = 120)
    private String name;

    /** "IN_APP,EMAIL,SMS,WHATSAPP" */
    @Column(nullable = false, length = 60)
    private String channels;

    @Column(length = 160)
    private String subject;

    @Column(columnDefinition = "TEXT")
    private String body;

    /** Short text for SMS and WhatsApp; the body when empty. */
    @Column(name = "short_body", length = 480)
    private String shortBody;

    @Column(name = "book_button")
    private Boolean bookButton;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private Audience audience;

    /** LAPSED: no visit for this many weeks. RECENT and NEW_CLIENTS: within this many weeks. */
    @Column(name = "audience_weeks")
    private Integer audienceWeeks;

    @Column(name = "audience_service_id")
    private Long audienceServiceId;

    @Column(name = "audience_service_name", length = 150)
    private String audienceServiceName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Status status;

    /** When it goes out (UTC). */
    @Column(name = "scheduled_at")
    private LocalDateTime scheduledAt;

    @Column(name = "started_at")
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @Column(name = "automation_id")
    private Long automationId;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_by_name", length = 120)
    private String createdByName;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
        if (createdAt == null) createdAt = updatedAt;
    }
}
