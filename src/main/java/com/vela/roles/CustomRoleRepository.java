package com.vela.roles;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface CustomRoleRepository extends JpaRepository<CustomRole, Long> {

    /** Roles made for this salon plus the admin's roles for every salon. */
    @Query("SELECT r FROM CustomRole r WHERE r.salonId IS NULL OR r.salonId = :salonId ORDER BY r.baseRole, r.name")
    List<CustomRole> visibleTo(@Param("salonId") Long salonId);

    /** Only the admin's roles for every salon. */
    @Query("SELECT r FROM CustomRole r WHERE r.salonId IS NULL ORDER BY r.baseRole, r.name")
    List<CustomRole> platformWide();

    List<CustomRole> findAllByOrderByBaseRoleAscNameAsc();

    java.util.Optional<CustomRole> findFirstBySalonIdAndSystemKey(Long salonId, String systemKey);

    List<CustomRole> findBySalonIdIsNullAndNameIgnoreCase(String name);

    List<CustomRole> findBySalonIdAndNameIgnoreCase(Long salonId, String name);
}
