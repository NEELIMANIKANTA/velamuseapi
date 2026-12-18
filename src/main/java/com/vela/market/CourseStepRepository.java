package com.vela.market;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface CourseStepRepository extends JpaRepository<CourseStep, Long> {
    List<CourseStep> findByCourseIdOrderByPositionAsc(Long courseId);

    List<CourseStep> findByVideoId(String videoId);

    List<CourseStep> findByFileIdsContaining(String id);
}
