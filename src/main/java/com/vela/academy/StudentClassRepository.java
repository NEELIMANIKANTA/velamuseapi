package com.vela.academy;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StudentClassRepository extends JpaRepository<StudentClass, Long> {

    List<StudentClass> findBySalonIdOrderByNameAsc(Long salonId);

    List<StudentClass> findAllByOrderBySalonIdAscNameAsc();

    boolean existsBySalonIdAndNameIgnoreCase(Long salonId, String name);

    long countBySalonId(Long salonId);
}
