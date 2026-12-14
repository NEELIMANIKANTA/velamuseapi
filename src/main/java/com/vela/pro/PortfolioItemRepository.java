package com.vela.pro;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface PortfolioItemRepository extends JpaRepository<PortfolioItem, Long> {
    List<PortfolioItem> findByOwnerUserIdOrderByCreatedAtDesc(Long ownerUserId);

    List<PortfolioItem> findByOwnerUserIdIn(Collection<Long> ownerUserIds);

    List<PortfolioItem> findByConsentClientUserIdOrderByCreatedAtDesc(Long clientUserId);

    boolean existsByOwnerUserIdAndFromPracticeId(Long ownerUserId, Long fromPracticeId);
}
