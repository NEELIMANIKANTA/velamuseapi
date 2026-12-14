package com.vela.summary;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ConsultationShareRepository extends JpaRepository<ConsultationShare, Long> {

    Optional<ConsultationShare> findByTokenHash(String tokenHash);

    List<ConsultationShare> findByConsultationIdOrderByCreatedAtDesc(String consultationId);
}
