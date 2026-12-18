package com.vela.market;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface CourseRepository extends JpaRepository<Course, Long> {
    List<Course> findByStatusOrderByPublishedAtDesc(Course.Status status);

    List<Course> findByCreatedByUserIdOrderByIdDesc(Long userId);

    List<Course> findByEducatorIdOrderByIdDesc(Long educatorId);

    List<Course> findAllByOrderByIdDesc();

    long countByStatus(Course.Status status);

    List<Course> findByCoverId(String coverId);
}
