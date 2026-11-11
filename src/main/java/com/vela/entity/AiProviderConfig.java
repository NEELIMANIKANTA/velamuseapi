package com.vela.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Platform-wide AI provider settings (single row, id = 1).
 * API keys set here by an admin override the server defaults from secrets.properties.
 * Keys are never returned to the app; only whether one is configured.
 */
@Entity
@Table(name = "ai_provider_config")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AiProviderConfig {

    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id;

    /** "gemini" or "openai" */
    @Column(name = "provider", nullable = false, length = 20)
    @Builder.Default
    private String provider = "gemini";

    @Column(name = "gemini_model", nullable = false, length = 80)
    @Builder.Default
    private String geminiModel = "gemini-3.8-flash";

    @Column(name = "openai_model", nullable = false, length = 80)
    @Builder.Default
    private String openAiModel = "gpt-4o";

    @Column(name = "multimodal_enabled", nullable = false)
    @Builder.Default
    private Boolean multimodalEnabled = true;

    /** Admin switch: false = the AI is off everywhere and staff write the analysis themselves. Null = on. */
    @Column(name = "ai_enabled")
    private Boolean aiEnabled;

    /** Comma-separated salon ids where the AI is off even though it is on platform-wide. */
    @Column(name = "ai_disabled_salons", length = 2000)
    private String aiDisabledSalons;

    @Column(name = "gemini_api_key", length = 300)
    private String geminiApiKey;

    @Column(name = "openai_api_key", length = 300)
    private String openAiApiKey;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    public void touch() {
        updatedAt = LocalDateTime.now();
    }
}
