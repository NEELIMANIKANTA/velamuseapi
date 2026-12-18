package com.vela.market;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface OfferRequestRepository extends JpaRepository<OfferRequest, Long> {
    List<OfferRequest> findByEducatorIdOrderByIdDesc(Long educatorId);

    List<OfferRequest> findByFromUserIdOrderByIdDesc(Long fromUserId);

    long countByEducatorIdAndStatus(Long educatorId, OfferRequest.Status status);
}
