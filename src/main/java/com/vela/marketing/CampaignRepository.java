package com.vela.marketing;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface CampaignRepository extends JpaRepository<Campaign, Long> {
    List<Campaign> findBySalonIdAndAutomationIdIsNullOrderByCreatedAtDesc(Long salonId);

    List<Campaign> findByStatusAndScheduledAtLessThanEqual(Campaign.Status status, LocalDateTime now);

    List<Campaign> findByStatus(Campaign.Status status);

    Optional<Campaign> findFirstByAutomationId(Long automationId);
}
