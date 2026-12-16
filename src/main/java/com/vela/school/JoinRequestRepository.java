package com.vela.school;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface JoinRequestRepository extends JpaRepository<JoinRequest, Long> {
    List<JoinRequest> findBySalonIdAndStatusOrderByCreatedAtDesc(Long salonId, JoinRequest.Status status);

    List<JoinRequest> findTop50BySalonIdAndStatusNotOrderByDecidedAtDesc(Long salonId, JoinRequest.Status status);

    List<JoinRequest> findByEmailIgnoreCaseAndStatus(String email, JoinRequest.Status status);

    long countBySalonIdAndStatus(Long salonId, JoinRequest.Status status);
}
