package com.vela.marketing;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RecipientRepository extends JpaRepository<Recipient, Long> {
    Optional<Recipient> findByToken(String token);

    List<Recipient> findByStatusOrderByIdAsc(Recipient.Status status, Pageable page);

    long countByCampaignIdAndStatus(Long campaignId, Recipient.Status status);

    List<Recipient> findByCampaignIdOrderByIdAsc(Long campaignId, Pageable page);

    /** channel, status, count, opened count */
    @Query("select r.channel, r.status, count(r), count(r.openedAt) from Recipient r where r.campaignId = :id group by r.channel, r.status")
    List<Object[]> stats(@Param("id") Long campaignId);
}
