package com.vela.home;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** A slide in the Home carousel. salonId null = shown at every studio (admins only). */
@Entity
@Table(name = "home_banner", indexes = @Index(name = "idx_banner_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class HomeBanner {

    /** What tapping the slide's button opens. */
    public enum LinkType { NONE, SERVICE, PACKAGE, MEMBERSHIP, BOOK, URL, PAGE, CATEGORY }

    /** Pages in the client app a slide can open (link type PAGE). */
    public static final java.util.Set<String> PAGES = java.util.Set.of("bookings", "journey", "inspiration", "packages");

    /** Stored as plain text (no database list of allowed values). */
    public static class LinkTypeText extends com.vela.config.EnumText<LinkType> {
        public LinkTypeText() {
            super(LinkType.class);
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(nullable = false, length = 80)
    private String title;

    @Column(length = 200)
    private String subtitle;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "button_text", length = 30)
    private String buttonText;

    @Convert(converter = LinkTypeText.class)
    @Column(name = "link_type", length = 12)
    private LinkType linkType;

    /** Service id, package id or web address, depending on linkType. */
    @Column(name = "link_value", length = 500)
    private String linkValue;

    @Column(name = "starts_on")
    private LocalDate startsOn;

    @Column(name = "ends_on")
    private LocalDate endsOn;

    @Column(name = "active")
    private Boolean active;

    @Column(name = "sort_order")
    private Integer sortOrder;

    @Column(name = "created_by")
    private Long createdBy;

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
}
