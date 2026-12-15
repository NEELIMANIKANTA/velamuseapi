package com.vela.marketing;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AutomationRepository extends JpaRepository<Automation, Long> {
    List<Automation> findBySalonId(Long salonId);

    Optional<Automation> findBySalonIdAndKind(Long salonId, Automation.Kind kind);

    List<Automation> findByEnabledTrue();
}
