package com.vela.market;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface SchoolCourseRepository extends JpaRepository<SchoolCourse, Long> {
    Optional<SchoolCourse> findBySalonIdAndCourseId(Long salonId, Long courseId);

    List<SchoolCourse> findBySalonIdOrderByIdDesc(Long salonId);
}
