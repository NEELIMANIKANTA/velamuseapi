package com.vela.repository;

import com.vela.entity.ConsultationRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ConsultationRecordRepository extends JpaRepository<ConsultationRecord, String> {

    List<ConsultationRecord> findAllByOrderByCreatedAtDesc();

    List<ConsultationRecord> findBySalonIdOrderByCreatedAtDesc(Long salonId);

    List<ConsultationRecord> findBySalonIdIsNullOrderByCreatedAtDesc();

    List<ConsultationRecord> findByClientEmailIgnoreCaseOrderByCreatedAtDesc(String clientEmail);

    List<ConsultationRecord> findBySupervisionStatusOrderBySupervisionRequestedAtAsc(String status);

    List<ConsultationRecord> findBySupervisionStatusAndSalonIdOrderBySupervisionRequestedAtAsc(String status, Long salonId);

    /** Approvals decided since a time (School Director dashboard: instructor activity). */
    List<ConsultationRecord> findBySalonIdAndSupervisionDecidedAtGreaterThanEqual(Long salonId, java.time.LocalDateTime from);

    List<ConsultationRecord> findBySignedAtAfter(java.time.LocalDateTime from);

    /** Consultations a person started or did (a student's own work). */
    List<ConsultationRecord> findTop200ByCreatedByUserIdOrStylistIdOrderByCreatedAtDesc(Long createdByUserId, Long stylistId);

    long countByCreatedByUserIdAndCreatedAtGreaterThanEqual(Long createdByUserId, java.time.LocalDateTime from);
}
