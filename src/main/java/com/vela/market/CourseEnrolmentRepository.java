package com.vela.market;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface CourseEnrolmentRepository extends JpaRepository<CourseEnrolment, Long> {
    Optional<CourseEnrolment> findByCourseIdAndUserId(Long courseId, Long userId);

    List<CourseEnrolment> findByUserIdOrderByIdDesc(Long userId);

    List<CourseEnrolment> findByCourseIdAndSalonIdOrderByIdDesc(Long courseId, Long salonId);

    List<CourseEnrolment> findByCourseId(Long courseId);
}
