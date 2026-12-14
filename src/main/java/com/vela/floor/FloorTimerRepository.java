package com.vela.floor;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface FloorTimerRepository extends JpaRepository<FloorTimer, Long> {

    List<FloorTimer> findBySalonIdAndStatusInAndCreatedAtAfterOrderByCreatedAtAsc(Long salonId, Collection<FloorTimer.Status> statuses, Instant after);

    List<FloorTimer> findByStatusInAndCreatedAtAfterOrderByCreatedAtAsc(Collection<FloorTimer.Status> statuses, Instant after);

    List<FloorTimer> findByOwnerUserIdAndStatusIn(Long ownerUserId, Collection<FloorTimer.Status> statuses);

    List<FloorTimer> findByCreatedByUserIdAndStatusIn(Long createdByUserId, Collection<FloorTimer.Status> statuses);

    List<FloorTimer> findByStatusAndEndsAtLessThanEqual(FloorTimer.Status status, Instant now);

    List<FloorTimer> findByStatusAndWarnMinutesGreaterThanAndWarnSentFalse(FloorTimer.Status status, int warnMinutes);
}
