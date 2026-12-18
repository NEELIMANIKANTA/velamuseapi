package com.vela.market;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface CoursePurchaseRepository extends JpaRepository<CoursePurchase, Long> {
    List<CoursePurchase> findByCourseIdOrderByIdDesc(Long courseId);

    List<CoursePurchase> findByBuyerUserIdOrderByIdDesc(Long userId);

    List<CoursePurchase> findBySalonIdOrderByIdDesc(Long salonId);

    List<CoursePurchase> findByEducatorIdOrderByIdDesc(Long educatorId);

    List<CoursePurchase> findAllByOrderByIdDesc();
}
