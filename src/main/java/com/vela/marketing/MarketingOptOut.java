package com.vela.marketing;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** A client said no to one business's marketing on one channel (from an unsubscribe link or their settings). */
@Entity
@Table(name = "marketing_optout", uniqueConstraints = @UniqueConstraint(name = "uk_mkt_optout", columnNames = {"user_id", "salon_id", "channel"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MarketingOptOut {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(nullable = false, length = 12)
    private String channel;

    /** LINK (unsubscribe link), SETTINGS (the client's own screen) or ONE_CLICK (email client button). */
    @Column(length = 12)
    private String source;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    @PrePersist
    void created() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
