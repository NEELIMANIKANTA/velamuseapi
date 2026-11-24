package com.vela.ai;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.List;

public interface AiUsageRepository extends JpaRepository<AiUsage, Long> {

    List<AiUsage> findByCreatedAtGreaterThanEqualOrderByCreatedAtDesc(LocalDateTime from);
}
