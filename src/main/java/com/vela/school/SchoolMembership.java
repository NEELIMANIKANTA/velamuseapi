package com.vela.school;

import com.vela.entity.Role;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

/**
 * One person's place at one school (or salon), so one login can work at several.
 *
 * The school a person is working in right now lives on their account (salon, roles, custom roles, "needs approval"),
 * exactly as before, so everything that reads "the person's school" keeps working. This row keeps the same things for
 * each school, and switching school swaps them. For the current school the account is the truth; this row is a copy
 * refreshed at every switch.
 */
@Entity
@Table(name = "school_memberships",
        uniqueConstraints = @UniqueConstraint(name = "uk_school_membership", columnNames = {"user_id", "salon_id"}),
        indexes = {@Index(name = "idx_membership_salon", columnList = "salon_id"),
                   @Index(name = "idx_membership_token", columnList = "invite_token")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SchoolMembership {

    public enum Status { INVITED, ACTIVE, DECLINED, ENDED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 10, nullable = false)
    private Status status;

    /** Their roles at this school (never Client or Admin, which belong to the person). */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "school_membership_roles", joinColumns = @JoinColumn(name = "membership_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "role", length = 30)
    @Builder.Default
    private Set<Role> roles = new HashSet<>();

    @Enumerated(EnumType.STRING)
    @Column(name = "active_role", length = 30)
    private Role activeRole;

    /** Custom role per built-in role at this school, as "ROLE_STYLIST=12,ROLE_MANAGER=3". */
    @Column(name = "custom_roles", length = 300)
    private String customRoles;

    @Column(name = "needs_approval")
    private Boolean needsApproval;

    /** A student's place at this school while they work in another one (the school_student_progress row, as JSON). */
    @Lob
    @Column(name = "kept_progress", columnDefinition = "LONGTEXT")
    private String keptProgress;

    /** For a student invite: the course and start date to begin with. */
    @Column(name = "programme", length = 80)
    private String programme;

    @Column(name = "start_date")
    private java.time.LocalDate startDate;

    /** The link in the invite email. Cleared once answered. */
    @Column(name = "invite_token", length = 64)
    private String inviteToken;

    @Column(name = "invited_by_user_id")
    private Long invitedByUserId;

    @Column(name = "invited_by_name", length = 150)
    private String invitedByName;

    @Column(name = "invited_at")
    private Instant invitedAt;

    @Column(name = "answered_at")
    private Instant answeredAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "ended_by_name", length = 150)
    private String endedByName;

    @Column(name = "created_at")
    private Instant createdAt;
}
