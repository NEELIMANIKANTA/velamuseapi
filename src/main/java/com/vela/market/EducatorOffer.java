package com.vela.market;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** An education service an educator offers: a live class, coaching or a workshop. People ask about it in the app. */
@Entity
@Table(name = "market_offers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EducatorOffer {
    public enum Kind { LIVE_CLASS, COACHING, WORKSHOP, OTHER }

    public enum Where { ONLINE, IN_PERSON, BOTH }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "educator_id", nullable = false)
    private Long educatorId;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(length = 2000)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Kind kind;

    @Enumerated(EnumType.STRING)
    @Column(name = "where_held", length = 10)
    private Where whereHeld;

    @Column(length = 120)
    private String city;

    /** null = "Ask for a price". */
    private Double price;

    /** For example "per hour" or "per person". */
    @Column(name = "price_note", length = 60)
    private String priceNote;

    @Column(length = 60)
    private String duration;

    @Builder.Default
    private Boolean active = true;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
