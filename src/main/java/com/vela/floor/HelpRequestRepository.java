package com.vela.floor;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface HelpRequestRepository extends JpaRepository<HelpRequest, Long> {

    List<HelpRequest> findBySalonIdAndStatusInAndCreatedAtAfterOrderByCreatedAtAsc(Long salonId, Collection<HelpRequest.Status> statuses, Instant after);

    List<HelpRequest> findByStatusInAndCreatedAtAfterOrderByCreatedAtAsc(Collection<HelpRequest.Status> statuses, Instant after);

    List<HelpRequest> findTop5ByRequesterUserIdOrderByCreatedAtDesc(Long requesterUserId);
}
