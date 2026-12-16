package com.vela.leave;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StudentMentorRepository extends JpaRepository<StudentMentor, Long> {

    List<StudentMentor> findByMentorUserId(Long mentorUserId);

    List<StudentMentor> findByStudentUserId(Long studentUserId);

    List<StudentMentor> findBySalonId(Long salonId);
}
