package com.vela.followup;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface ConsultationFollowUpRepository extends JpaRepository<ConsultationFollowUp, Long> {

    boolean existsByConsultationIdAndKind(String consultationId, ConsultationFollowUp.Kind kind);

    List<ConsultationFollowUp> findByClientUserIdAndKindAndRatedAtIsNullAndSentAtAfterOrderBySentAtDesc(
            Long clientUserId, ConsultationFollowUp.Kind kind, LocalDateTime after);

    Optional<ConsultationFollowUp> findFirstByClientUserIdAndKindOrderBySentAtDesc(Long clientUserId, ConsultationFollowUp.Kind kind);

    List<ConsultationFollowUp> findByConsultationIdAndKindOrderBySentAtDesc(String consultationId, ConsultationFollowUp.Kind kind);
}
