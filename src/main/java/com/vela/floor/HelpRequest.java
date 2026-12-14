package com.vela.floor;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

/**
 * A student or stylist asking for help on the floor: their station, what they need and whether it is
 * urgent. It goes to the instructor (at a school) or to the manager and chosen senior stylists (at a
 * salon), and the sender sees when someone has seen it and is on the way.
 */
@Entity
@Table(name = "floor_help_request", indexes = {
        @Index(name = "idx_help_salon", columnList = "salon_id, status"),
        @Index(name = "idx_help_requester", columnList = "requester_user_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class HelpRequest {

    public enum Need { SECOND_OPINION, TECHNIQUE, CLIENT_HELP, OTHER }

    /** OPEN, then SEEN, then ON_THE_WAY, then DONE. The sender can CANCEL while it is still active. */
    public enum Status { OPEN, SEEN, ON_THE_WAY, DONE, CANCELLED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "salon_id", nullable = false)
    private Long salonId;

    @Column(name = "requester_user_id", nullable = false)
    private Long requesterUserId;

    @Column(name = "requester_name", length = 150)
    private String requesterName;

    /** STUDENT or STYLIST, for the floor dashboard. */
    @Column(name = "requester_role", length = 20)
    private String requesterRole;

    @Column(length = 20)
    private String station;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Need need;

    @Column(length = 200)
    private String note;

    @Column(nullable = false)
    private boolean urgent;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    @Builder.Default
    private Status status = Status.OPEN;

    @Column(name = "responder_user_id")
    private Long responderUserId;

    @Column(name = "responder_name", length = 150)
    private String responderName;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "seen_at")
    private Instant seenAt;

    @Column(name = "on_way_at")
    private Instant onWayAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    public boolean active() {
        return status == Status.OPEN || status == Status.SEEN || status == Status.ON_THE_WAY;
    }
}
