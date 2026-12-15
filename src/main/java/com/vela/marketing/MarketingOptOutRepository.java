package com.vela.marketing;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface MarketingOptOutRepository extends JpaRepository<MarketingOptOut, Long> {
    List<MarketingOptOut> findBySalonId(Long salonId);

    List<MarketingOptOut> findByUserId(Long userId);

    Optional<MarketingOptOut> findByUserIdAndSalonIdAndChannel(Long userId, Long salonId, String channel);
}
