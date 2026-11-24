package com.vela.ai;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/** One request to the AI provider: who asked, for which studio, how many tokens it used and how long it took. */
@Entity
@Table(name = "ai_usage", indexes = {
        @Index(name = "idx_ai_usage_time", columnList = "created_at"),
        @Index(name = "idx_ai_usage_user", columnList = "user_id"),
        @Index(name = "idx_ai_usage_salon", columnList = "salon_id")
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiUsage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "user_id")
    private Long userId;

    /** Name, email and role at the time of the request (kept if the account changes later). */
    @Column(name = "user_name", length = 150)
    private String userName;

    @Column(name = "user_email", length = 150)
    private String userEmail;

    @Column(length = 30)
    private String role;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "consultation_id", length = 64)
    private String consultationId;

    /** CONSULTATION (an analysis) or TEST (an admin checking the key). */
    @Column(length = 20, nullable = false)
    private String purpose;

    @Column(length = 20)
    private String provider;

    @Column(length = 80)
    private String model;

    @Column(name = "prompt_tokens")
    private Integer promptTokens;

    @Column(name = "output_tokens")
    private Integer outputTokens;

    @Column(name = "total_tokens")
    private Integer totalTokens;

    private Integer images;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(nullable = false)
    private Boolean success;

    @Column(length = 300)
    private String error;
}
