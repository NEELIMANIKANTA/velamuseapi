package com.vela.market;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface EducatorRepository extends JpaRepository<Educator, Long> {
    Optional<Educator> findByUserId(Long userId);

    List<Educator> findAllByOrderByIdDesc();

    Optional<Educator> findByStripeAccountId(String stripeAccountId);

    List<Educator> findByStatusOrderByDisplayNameAsc(Educator.Status status);
}
