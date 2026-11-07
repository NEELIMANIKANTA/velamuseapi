package com.vela.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * A correction to a signed consultation. Signed records are never edited; changes are
 * added here with who made them, when and why.
 */
@Entity
@Table(name = "consultation_amendments", indexes = @Index(name = "idx_amend_consult", columnList = "consultation_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ConsultationAmendment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "consultation_id", nullable = false, length = 64)
    private String consultationId;

    @Column(name = "author_user_id", nullable = false)
    private Long authorUserId;

    @Column(name = "author_name", length = 150)
    private String authorName;

    @Column(name = "author_role", length = 30)
    private String authorRole;

    @Column(name = "reason", nullable = false, length = 500)
    private String reason;

    /** What changed, as JSON (e.g. {"agreedFormula": "new formula"}). */
    @Lob
    @Column(name = "changes", columnDefinition = "LONGTEXT")
    private String changes;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }
}
