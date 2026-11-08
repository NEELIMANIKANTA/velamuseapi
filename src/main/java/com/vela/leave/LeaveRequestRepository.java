package com.vela.leave;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

public interface LeaveRequestRepository extends JpaRepository<LeaveRequest, Long> {

    List<LeaveRequest> findByUserIdOrderByStartDateDesc(Long userId);

    List<LeaveRequest> findByStatusOrderByStartDateAsc(LeaveRequest.Status status);

    List<LeaveRequest> findBySalonIdAndStatusOrderByStartDateAsc(Long salonId, LeaveRequest.Status status);

    List<LeaveRequest> findByUserIdInAndStatusOrderByStartDateAsc(Collection<Long> userIds, LeaveRequest.Status status);

    /** Requests of this person that overlap the given days (any of the given statuses). */
    @Query("select l from LeaveRequest l where l.userId = :userId and l.status in :statuses "
            + "and l.startDate <= :to and l.endDate >= :from")
    List<LeaveRequest> overlapping(@Param("userId") Long userId, @Param("from") LocalDate from,
                                   @Param("to") LocalDate to, @Param("statuses") Collection<LeaveRequest.Status> statuses);

    /** Approved or pending time off at a salon that touches the given days (manager calendar). */
    @Query("select l from LeaveRequest l where l.salonId = :salonId and l.status in :statuses "
            + "and l.startDate <= :to and l.endDate >= :from order by l.startDate asc")
    List<LeaveRequest> salonCalendar(@Param("salonId") Long salonId, @Param("from") LocalDate from,
                                     @Param("to") LocalDate to, @Param("statuses") Collection<LeaveRequest.Status> statuses);
}
