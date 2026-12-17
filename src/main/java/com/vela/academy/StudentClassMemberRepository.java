package com.vela.academy;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

public interface StudentClassMemberRepository extends JpaRepository<StudentClassMember, Long> {

    List<StudentClassMember> findByClassId(Long classId);

    List<StudentClassMember> findByClassIdIn(Collection<Long> classIds);

    @Transactional
    void deleteByClassId(Long classId);

    List<StudentClassMember> findByStudentUserIdIn(Collection<Long> studentUserIds);

    boolean existsByClassIdAndStudentUserId(Long classId, Long studentUserId);

    @Transactional
    long deleteByClassIdAndStudentUserId(Long classId, Long studentUserId);
}
