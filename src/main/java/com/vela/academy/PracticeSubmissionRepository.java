package com.vela.academy;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PracticeSubmissionRepository extends JpaRepository<PracticeSubmission, Long> {

    List<PracticeSubmission> findByStudentUserIdOrderByCreatedAtDesc(Long studentUserId);

    List<PracticeSubmission> findBySalonIdAndStatusOrderByCreatedAtAsc(Long salonId, PracticeSubmission.Status status);

    List<PracticeSubmission> findByStatusOrderByCreatedAtAsc(PracticeSubmission.Status status);

    boolean existsByVideoId(String videoId);
}
