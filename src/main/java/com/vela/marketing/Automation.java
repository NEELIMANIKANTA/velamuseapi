package com.vela.marketing;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** An automatic message a business can turn on: we miss you, happy birthday or welcome after the first visit. */
@Entity
@Table(name = "marketing_automation", uniqueConstraints = @UniqueConstraint(name = "uk_mkt_auto", columnNames = {"salon_id", "kind"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Automation {

    public enum Kind { WE_MISS_YOU, BIRTHDAY, WELCOME }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Kind kind;

    @Column(name = "enabled")
    private Boolean enabled;

    @Column(nullable = false, length = 60)
    private String channels;

    @Column(length = 160)
    private String subject;

    @Column(columnDefinition = "TEXT")
    private String body;

    @Column(name = "short_body", length = 480)
    private String shortBody;

    @Column(name = "book_button")
    private Boolean bookButton;

    /** WE_MISS_YOU: weeks without a visit. WELCOME: days after the first visit. */
    @Column(name = "wait_value")
    private Integer waitValue;

    @Column(name = "updated_by", length = 160)
    private String updatedBy;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }
}
