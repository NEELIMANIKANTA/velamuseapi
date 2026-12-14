package com.vela.pro;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

/** One piece of work in a portfolio: photos (before and after) or a video, with the client's permission when needed. */
@Entity
@Table(name = "portfolio_item", indexes = @Index(name = "ix_portfolio_owner", columnList = "owner_user_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PortfolioItem {

    /** CLIENT: a real client (needs their permission to share). MANNEQUIN, ASSIGNMENT, OTHER: no client in it. */
    public enum Category { CLIENT, MANNEQUIN, ASSIGNMENT, OTHER }

    public enum Visibility { PRIVATE, SHARED }

    /**
     * NOT_NEEDED: no client. NEEDED: a client photo nobody asked about yet. REQUESTED: waiting for the client in the app.
     * GIVEN: the client agreed (in the app, or a signed photo release). DECLINED / WITHDRAWN: the client said no.
     */
    public enum Consent { NOT_NEEDED, NEEDED, REQUESTED, GIVEN, DECLINED, WITHDRAWN }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_user_id", nullable = false)
    private Long ownerUserId;

    @Column(name = "owner_name", length = 160)
    private String ownerName;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(length = 120, nullable = false)
    private String title;

    @Column(length = 600)
    private String caption;

    @Column(name = "service_name", length = 80)
    private String serviceName;

    @Enumerated(EnumType.STRING)
    @Column(length = 12, nullable = false)
    private Category category;

    @Enumerated(EnumType.STRING)
    @Column(length = 10, nullable = false)
    private Visibility visibility;

    /** The "before" photo (optional). */
    @Column(name = "before_media_id", length = 36)
    private String beforeMediaId;

    /** Photos or one video (academy_videos ids), comma separated. */
    @Column(name = "media_ids", length = 300, nullable = false)
    private String mediaIds;

    @Enumerated(EnumType.STRING)
    @Column(length = 12, nullable = false)
    private Consent consent;

    /** APP or SIGNED (a paper or emailed photo release). */
    @Column(name = "consent_method", length = 8)
    private String consentMethod;

    @Column(name = "consent_client_user_id")
    private Long consentClientUserId;

    @Column(name = "consent_client_name", length = 160)
    private String consentClientName;

    @Column(name = "consent_at")
    private LocalDateTime consentAt;

    @Column(name = "from_practice_id")
    private Long fromPracticeId;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    void created() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }

    public List<String> mediaList() {
        if (mediaIds == null || mediaIds.isBlank()) return List.of();
        return Arrays.stream(mediaIds.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    /** Can people outside the business see it (share link, client search)? The business switch is checked separately. */
    public boolean showable() {
        return visibility == Visibility.SHARED && (consent == Consent.NOT_NEEDED || consent == Consent.GIVEN);
    }
}
