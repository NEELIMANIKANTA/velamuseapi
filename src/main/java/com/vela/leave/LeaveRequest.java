package com.vela.leave;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Time off asked for by a stylist or a student. Dates are whole days in the salon's calendar. */
@Entity
@Table(name = "leave_requests", indexes = {
        @Index(name = "idx_leave_user", columnList = "user_id"),
        @Index(name = "idx_leave_salon_status", columnList = "salon_id,status")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LeaveRequest {

    public enum Status { PENDING, APPROVED, REJECTED, CANCELLED }

    public enum Type { VACATION, SICK, PERSONAL, OTHER }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "user_name", length = 150)
    private String userName;

    /** ROLE_STYLIST or ROLE_STUDENT at the time of the request. */
    @Column(name = "requester_role", nullable = false, length = 20)
    private String requesterRole;

    @Column(name = "salon_id")
    private Long salonId;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "leave_type", nullable = false, length = 12)
    private Type type;

    @Column(length = 500)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    @Builder.Default
    private Status status = Status.PENDING;

    @Column(name = "decided_by_id")
    private Long decidedById;

    @Column(name = "decided_by_name", length = 150)
    private String decidedByName;

    @Column(name = "decision_note", length = 300)
    private String decisionNote;

    @Column(name = "decided_at")
    private LocalDateTime decidedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public int days() {
        return (int) (endDate.toEpochDay() - startDate.toEpochDay()) + 1;
    }
}
