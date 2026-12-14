package com.vela.academy;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface PracticeActivityRepository extends JpaRepository<PracticeActivity, Long> {

    List<PracticeActivity> findBySalonIdOrderBySortOrderAscIdAsc(Long salonId);

    boolean existsBySalonId(Long salonId);

    @Transactional
    void deleteBySalonId(Long salonId);
}
