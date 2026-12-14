package com.vela.academy;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SkillGradeRepository extends JpaRepository<SkillGrade, Long> {

    List<SkillGrade> findByStudentUserId(Long studentUserId);
}
