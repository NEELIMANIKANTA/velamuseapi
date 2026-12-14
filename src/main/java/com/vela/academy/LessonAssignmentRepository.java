package com.vela.academy;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LessonAssignmentRepository extends JpaRepository<LessonAssignment, Long> {

    List<LessonAssignment> findByStudentUserIdOrderByCreatedAtDesc(Long studentUserId);

    List<LessonAssignment> findByLessonId(Long lessonId);

    List<LessonAssignment> findByStudentUserIdIn(java.util.Collection<Long> studentUserIds);

    List<LessonAssignment> findBySalonId(Long salonId);

    long countByLessonId(Long lessonId);

    boolean existsByLessonIdAndStudentUserId(Long lessonId, Long studentUserId);
}
