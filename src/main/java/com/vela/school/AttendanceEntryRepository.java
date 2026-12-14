package com.vela.school;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AttendanceEntryRepository extends JpaRepository<AttendanceEntry, Long> {

    List<AttendanceEntry> findByStudentUserIdOrderByDayDescIdDesc(Long studentUserId);

    List<AttendanceEntry> findByStudentUserIdAndDay(Long studentUserId, LocalDate day);

    Optional<AttendanceEntry> findFirstByStudentUserIdAndStatus(Long studentUserId, AttendanceEntry.Status status);

    List<AttendanceEntry> findBySalonIdAndStatusInOrderByDayAscIdAsc(Long salonId, Collection<AttendanceEntry.Status> statuses);

    List<AttendanceEntry> findByStudentUserIdIn(Collection<Long> studentUserIds);

    List<AttendanceEntry> findBySalonIdAndDayBetweenOrderByDayAscStudentNameAsc(Long salonId, LocalDate from, LocalDate to);

    List<AttendanceEntry> findByStatus(AttendanceEntry.Status status);
}
