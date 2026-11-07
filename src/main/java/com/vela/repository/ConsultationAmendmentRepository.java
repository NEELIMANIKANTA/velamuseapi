package com.vela.repository;

import com.vela.entity.ConsultationAmendment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ConsultationAmendmentRepository extends JpaRepository<ConsultationAmendment, Long> {

    List<ConsultationAmendment> findByConsultationIdOrderByCreatedAtAsc(String consultationId);

    long countByConsultationId(String consultationId);
}
