package com.vela.repository;

import com.vela.entity.AuditCategory;
import com.vela.entity.AuditLog;
import com.vela.entity.AuditOperationType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, Long>, JpaSpecificationExecutor<AuditLog> {

    @Query("SELECT COUNT(a) FROM AuditLog a WHERE (:actorUserId IS NULL OR a.actorUserId = :actorUserId)")
    long countTotal(@Param("actorUserId") Long actorUserId);

    @Query("SELECT COUNT(a) FROM AuditLog a WHERE a.operationType = :type AND (:actorUserId IS NULL OR a.actorUserId = :actorUserId)")
    long countByOperationType(@Param("type") AuditOperationType type, @Param("actorUserId") Long actorUserId);
}
