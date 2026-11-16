package com.vela.followup;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * A message sent to a client after a consultation: the 2-day check-in (with their 1-5 rating once they answer),
 * the "time for your refresh" reminder, or a weekly tip from their care plan. One row per message, so each goes once.
 */
@Entity
@Table(name = "consultation_followups", indexes = {
        @Index(name = "idx_followup_consultation", columnList = "consultation_id"),
        @Index(name = "idx_followup_client", columnList = "client_user_id")
})
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConsultationFollowUp {

    public enum Kind { CHECK_IN, REFRESH_DUE, TIP }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "consultation_id", length = 64, nullable = false)
    private String consultationId;

    @Column(name = "client_user_id", nullable = false)
    private Long clientUserId;

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    private Kind kind;

    @Column(name = "sent_at", nullable = false)
    private LocalDateTime sentAt;

    /** Check-in only: 1 (not happy) to 5 (love it). */
    private Integer rating;

    @Column(length = 300)
    private String note;

    @Column(name = "rated_at")
    private LocalDateTime ratedAt;

    /** Tips only: which item of the care plan was sent. */
    @Column(name = "tip_index")
    private Integer tipIndex;
}
