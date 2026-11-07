package com.vela.catalog;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ServiceReviewRepository extends JpaRepository<ServiceReview, Long> {

    List<ServiceReview> findByServiceIdOrderByCreatedAtDesc(Long serviceId);

    boolean existsByBookingId(String bookingId);
}
