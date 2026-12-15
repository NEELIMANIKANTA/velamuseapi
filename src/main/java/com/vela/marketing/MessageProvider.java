package com.vela.marketing;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Sending keys for texts or WhatsApp: a business's own (salonId set) or the Vela Muse default (salonId null).
 * Plain settings are stored as JSON; secrets (tokens, passwords) as encrypted JSON and never sent back to screens.
 */
@Entity
@Table(name = "message_provider", uniqueConstraints = @UniqueConstraint(name = "uk_msgprov", columnNames = {"scope_key", "channel"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MessageProvider {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Null for the Vela Muse default. */
    @Column(name = "salon_id")
    private Long salonId;

    /** "DEFAULT" or the salon id, so the unique key also covers the default row. */
    @Column(name = "scope_key", nullable = false, length = 20)
    private String scopeKey;

    @Column(nullable = false, length = 12)
    private String channel;

    /** TWILIO, META_CLOUD or GENERIC_HTTP (see ProviderCatalog). */
    @Column(nullable = false, length = 20)
    private String provider;

    @Column(name = "enabled")
    private Boolean enabled;

    @Column(name = "settings_json", columnDefinition = "TEXT")
    private String settingsJson;

    /** Encrypted with SecretBox. */
    @Column(name = "secrets_enc", columnDefinition = "TEXT")
    private String secretsEnc;

    @Column(name = "updated_by", length = 160)
    private String updatedBy;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = LocalDateTime.now();
    }

    static String scopeOf(Long salonId) {
        return salonId == null ? "DEFAULT" : String.valueOf(salonId);
    }
}
