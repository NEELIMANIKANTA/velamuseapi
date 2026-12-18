package com.vela.market;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface EducatorOfferRepository extends JpaRepository<EducatorOffer, Long> {
    List<EducatorOffer> findByEducatorIdOrderByIdDesc(Long educatorId);

    List<EducatorOffer> findByActiveTrueOrderByIdDesc();
}
