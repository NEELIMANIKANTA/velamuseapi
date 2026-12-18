package com.vela.school;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface SchoolMembershipRepository extends JpaRepository<SchoolMembership, Long> {

    List<SchoolMembership> findByUserIdOrderByIdAsc(Long userId);

    List<SchoolMembership> findByUserIdAndStatus(Long userId, SchoolMembership.Status status);

    Optional<SchoolMembership> findByUserIdAndSalonId(Long userId, Long salonId);

    List<SchoolMembership> findBySalonIdAndStatusIn(Long salonId, Collection<SchoolMembership.Status> statuses);

    List<SchoolMembership> findByUserIdInAndStatus(Collection<Long> userIds, SchoolMembership.Status status);

    Optional<SchoolMembership> findByInviteToken(String inviteToken);

    long countByUserIdAndStatus(Long userId, SchoolMembership.Status status);
}
