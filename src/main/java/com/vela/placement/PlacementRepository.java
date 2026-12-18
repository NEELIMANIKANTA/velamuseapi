package com.vela.placement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface PlacementRepository extends JpaRepository<Placement, Long> {

    List<Placement> findBySchoolIdOrderByStartDateDescIdDesc(Long schoolId);

    List<Placement> findBySalonIdOrderByStartDateDescIdDesc(Long salonId);

    List<Placement> findByStudentUserIdOrderByStartDateDescIdDesc(Long studentUserId);

    List<Placement> findByStudentUserIdAndStatusIn(Long studentUserId, Collection<Placement.Status> statuses);

    List<Placement> findByMentorUserIdAndStatusOrderByStartDateDesc(Long mentorUserId, Placement.Status status);

    List<Placement> findAllByOrderByStartDateDescIdDesc();

    long countByMentorUserIdAndStatus(Long mentorUserId, Placement.Status status);
}
