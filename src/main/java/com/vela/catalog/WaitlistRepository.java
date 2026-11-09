package com.vela.catalog;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface WaitlistRepository extends JpaRepository<WaitlistEntry, Long> {

    List<WaitlistEntry> findByClientUserIdOrderByDateAscCreatedAtAsc(Long clientUserId);

    List<WaitlistEntry> findBySalonIdAndDateAndStatusInOrderByCreatedAtAsc(Long salonId, LocalDate date,
                                                                           Collection<WaitlistEntry.Status> statuses);

    List<WaitlistEntry> findByClientUserIdAndServiceIdAndDateAndStatusIn(Long clientUserId, Long serviceId, LocalDate date,
                                                                         Collection<WaitlistEntry.Status> statuses);

    long countByClientUserIdAndStatusInAndDateGreaterThanEqual(Long clientUserId, Collection<WaitlistEntry.Status> statuses,
                                                               LocalDate from);

    @Modifying
    @Query("update WaitlistEntry w set w.status = com.vela.catalog.WaitlistEntry.Status.CLOSED "
            + "where w.date < :before and w.status in (com.vela.catalog.WaitlistEntry.Status.WAITING, com.vela.catalog.WaitlistEntry.Status.OFFERED)")
    int closePast(@Param("before") LocalDate before);

    @Modifying
    @Query("delete from WaitlistEntry w where w.clientUserId = :userId")
    int deleteForClient(@Param("userId") Long userId);
}
