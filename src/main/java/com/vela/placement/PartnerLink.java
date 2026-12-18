package com.vela.placement;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * A school and a separate salon that agree to take the school's students on placement. The school asks and the salon
 * accepts (or the Admin links them). Ending it keeps the row and its history.
 */
@Entity
@Table(name = "partner_links",
        uniqueConstraints = @UniqueConstraint(name = "uk_partner_link", columnNames = {"school_id", "salon_id"}),
        indexes = @Index(name = "idx_partner_salon", columnList = "salon_id"))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PartnerLink {

    public enum Status { REQUESTED, ACTIVE, DECLINED, ENDED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "school_id", nullable = false)
    private Long schoolId;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Status status;

    @Column(length = 300)
    private String note;

    @Column(name = "requested_by_name", length = 150)
    private String requestedByName;

    @Column(name = "requested_by_user_id")
    private Long requestedByUserId;

    @Column(name = "requested_at")
    private Instant requestedAt;

    @Column(name = "answered_by_name", length = 150)
    private String answeredByName;

    @Column(name = "answered_at")
    private Instant answeredAt;

    @Column(name = "ended_by_name", length = 150)
    private String endedByName;

    @Column(name = "ended_at")
    private Instant endedAt;
}
