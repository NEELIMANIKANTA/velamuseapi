package com.vela.academy;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ServiceLogRepository extends JpaRepository<ServiceLog, Long> {

    List<ServiceLog> findByStudentUserIdOrderByPerformedOnDescIdDesc(Long studentUserId);

    List<ServiceLog> findByStudentUserIdIn(Collection<Long> studentUserIds);

    List<ServiceLog> findBySalonIdAndStatusOrderByCreatedAtAsc(Long salonId, ServiceLog.Status status);

    List<ServiceLog> findByStatusOrderByCreatedAtAsc(ServiceLog.Status status);

    Optional<ServiceLog> findFirstBySourceAndSourceId(ServiceLog.Source source, String sourceId);

    List<ServiceLog> findBySourceAndSourceId(ServiceLog.Source source, String sourceId);
}
