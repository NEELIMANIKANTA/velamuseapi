package com.vela.repository;

import com.vela.entity.Role;
import com.vela.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    boolean existsByPhone(String phone);

    @Query("SELECT COUNT(u) > 0 FROM User u WHERE u.phone IS NOT NULL AND (u.phone = :e164 OR u.phone = :tenDigits OR u.phone = :raw)")
    boolean existsByPhoneVariations(@Param("e164") String e164, @Param("tenDigits") String tenDigits, @Param("raw") String raw);

    List<User> findByPhoneIn(java.util.Collection<String> phones);

    @Query("SELECT COUNT(DISTINCT u) FROM User u JOIN u.roles r WHERE r = :role AND u.active = true AND u.userId <> :exceptId")
    long countOtherActiveWithRole(@Param("role") Role role, @Param("exceptId") Long exceptId);

    Optional<User> findByAuthProviderAndProviderId(String authProvider, String providerId);

    @Query("SELECT u FROM User u JOIN u.roles r WHERE r = :role")
    List<User> findByRole(@Param("role") Role role);

    @Query(value = "SELECT DISTINCT u FROM User u JOIN u.roles r WHERE r = :role",
           countQuery = "SELECT COUNT(DISTINCT u) FROM User u JOIN u.roles r WHERE r = :role")
    Page<User> findByRole(@Param("role") Role role, Pageable pageable);

    @Query(value = "SELECT u FROM User u WHERE LOWER(u.fullName) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(u.email) LIKE LOWER(CONCAT('%', :search, '%')) OR u.phone LIKE CONCAT('%', :search, '%')")
    Page<User> findBySearch(@Param("search") String search, Pageable pageable);

    @Query(value = "SELECT DISTINCT u FROM User u JOIN u.roles r WHERE r = :role AND (LOWER(u.fullName) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(u.email) LIKE LOWER(CONCAT('%', :search, '%')) OR u.phone LIKE CONCAT('%', :search, '%'))",
           countQuery = "SELECT COUNT(DISTINCT u) FROM User u JOIN u.roles r WHERE r = :role AND (LOWER(u.fullName) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(u.email) LIKE LOWER(CONCAT('%', :search, '%')) OR u.phone LIKE CONCAT('%', :search, '%'))")
    Page<User> findByRoleAndSearch(@Param("role") Role role, @Param("search") String search, Pageable pageable);

    @Query("SELECT DISTINCT u FROM User u JOIN u.roles r WHERE r = :role")
    List<User> findAllWithRole(@Param("role") Role role);

    /**
     * Everyone with this role at the salon or school: people working there now, and people who belong to it but are
     * working in another of their schools (their role there is kept in school_memberships). Students count only at
     * the school they're in now; the Students list adds their places at other schools itself.
     */
    @Query("SELECT DISTINCT u FROM User u LEFT JOIN u.salon s LEFT JOIN u.roles r WHERE (s.salonId = :salonId AND r = :role)"
            + " OR EXISTS (SELECT 1 FROM SchoolMembership m JOIN m.roles mr WHERE m.userId = u.userId AND m.salonId = :salonId"
            + " AND m.status = com.vela.school.SchoolMembership.Status.ACTIVE AND mr = :role AND mr <> com.vela.entity.Role.ROLE_STUDENT AND (s IS NULL OR s.salonId <> :salonId))")
    List<User> findBySalonIdAndRole(@Param("salonId") Long salonId, @Param("role") Role role);

    /** Users of one salon, optionally filtered by role and/or search text (used for managers). */
    @Query(value = "SELECT DISTINCT u FROM User u LEFT JOIN u.roles r WHERE u.salon.salonId = :salonId"
            + " AND (:role IS NULL OR r = :role)"
            + " AND (:search IS NULL OR LOWER(u.fullName) LIKE LOWER(CONCAT('%', :search, '%'))"
            + " OR LOWER(u.email) LIKE LOWER(CONCAT('%', :search, '%')) OR u.phone LIKE CONCAT('%', :search, '%'))",
           countQuery = "SELECT COUNT(DISTINCT u) FROM User u LEFT JOIN u.roles r WHERE u.salon.salonId = :salonId"
            + " AND (:role IS NULL OR r = :role)"
            + " AND (:search IS NULL OR LOWER(u.fullName) LIKE LOWER(CONCAT('%', :search, '%'))"
            + " OR LOWER(u.email) LIKE LOWER(CONCAT('%', :search, '%')) OR u.phone LIKE CONCAT('%', :search, '%'))")
    Page<User> findInSalon(@Param("salonId") Long salonId, @Param("role") Role role,
                           @Param("search") String search, Pageable pageable);

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("UPDATE User u SET u.active = true WHERE u.active IS NULL")
    void backfillActiveStatus();

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("UPDATE User u SET u.verified = true WHERE u.verified IS NULL")
    void backfillVerifiedStatus();

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("UPDATE User u SET u.countryCode = '+1' WHERE u.countryCode IS NULL")
    void backfillCountryCode();
}
