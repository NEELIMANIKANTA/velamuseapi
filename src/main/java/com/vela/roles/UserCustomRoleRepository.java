package com.vela.roles;

import com.vela.entity.Role;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UserCustomRoleRepository extends JpaRepository<UserCustomRole, Long> {

    List<UserCustomRole> findByUserId(Long userId);

    Optional<UserCustomRole> findByUserIdAndBaseRole(Long userId, Role baseRole);

    List<UserCustomRole> findByUserIdIn(Collection<Long> userIds);

    long countByCustomRoleId(Long customRoleId);

    /** Assignments of everyone linked to the salon. */
    @Query("SELECT a FROM UserCustomRole a, User u WHERE u.userId = a.userId AND u.salon.salonId = :salonId")
    List<UserCustomRole> inSalon(@Param("salonId") Long salonId);

    @Modifying
    @Query("DELETE FROM UserCustomRole u WHERE u.customRoleId = :roleId")
    void deleteByCustomRoleId(@Param("roleId") Long roleId);
}
