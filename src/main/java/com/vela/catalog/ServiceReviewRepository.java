package com.vela.catalog;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ServiceReviewRepository extends JpaRepository<ServiceReview, Long> {

    List<ServiceReview> findByServiceIdOrderByCreatedAtDesc(Long serviceId);

    boolean existsByBookingId(String bookingId);

    List<ServiceReview> findByClientUserId(Long clientUserId);

    /** [average rating, number of reviews] for a service. */
    @org.springframework.data.jpa.repository.Query(
            "select avg(r.rating), count(r) from ServiceReview r where r.serviceId = :serviceId")
    List<Object[]> ratingOf(@org.springframework.data.repository.query.Param("serviceId") Long serviceId);
}
