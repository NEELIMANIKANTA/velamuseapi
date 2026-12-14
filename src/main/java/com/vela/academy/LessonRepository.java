package com.vela.academy;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LessonRepository extends JpaRepository<Lesson, Long> {

    /** A salon's own lessons plus platform-wide ones (salonId null). */
    List<Lesson> findBySalonIdOrSalonIdIsNullOrderByCreatedAtDesc(Long salonId);

    List<Lesson> findAllByOrderByCreatedAtDesc();

    List<Lesson> findByVideoId(String videoId);

    List<Lesson> findByFileIdsContaining(String fileId);
}
