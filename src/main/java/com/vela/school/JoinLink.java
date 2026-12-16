package com.vela.school;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * A school's student registration link (shown as a link and a QR code). Anyone with it can ask to join as a student;
 * with approval on (the default) the school approves each sign-up first. A new link replaces the old one, which stops working.
 */
@Entity
@Table(name = "school_join_links", indexes = {
        @Index(name = "idx_join_links_token", columnList = "token", unique = true),
        @Index(name = "idx_join_links_salon", columnList = "salon_id")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class JoinLink {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(name = "token", nullable = false, length = 40)
    private String token;

    /** Off: the link shows "not taking sign-ups" until turned on again. A replaced link is off for good (replaced = true). */
    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "replaced", nullable = false)
    private boolean replaced;

    /** On (default): every sign-up waits for the school's approval. Off: they become students right away. */
    @Column(name = "require_approval", nullable = false)
    private boolean requireApproval;

    @Column(name = "sign_ups", nullable = false)
    private int signUps;

    @Column(name = "created_by_name", length = 150)
    private String createdByName;

    @Column(name = "created_at")
    private Instant createdAt;
}
