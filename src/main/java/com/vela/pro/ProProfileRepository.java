package com.vela.pro;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProProfileRepository extends JpaRepository<ProProfile, Long> {
    Optional<ProProfile> findByShareToken(String shareToken);

    List<ProProfile> findByListedTrue();
}
