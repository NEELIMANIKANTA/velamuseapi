package com.vela.marketing;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AutomationLogRepository extends JpaRepository<AutomationLog, Long> {
    boolean existsByAutomationIdAndUserIdAndOccasion(Long automationId, Long userId, String occasion);
}
