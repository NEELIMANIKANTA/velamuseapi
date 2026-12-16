package com.vela.school;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface JoinLinkRepository extends JpaRepository<JoinLink, Long> {
    Optional<JoinLink> findByToken(String token);

    List<JoinLink> findBySalonIdAndReplacedFalse(Long salonId);
}
