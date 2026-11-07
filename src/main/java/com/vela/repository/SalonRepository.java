package com.vela.repository;

import com.vela.entity.Salon;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SalonRepository extends JpaRepository<Salon, Long> {
    Optional<Salon> findByName(String name);

    List<Salon> findByActive(boolean active);

    List<Salon> findBySalonTypeIgnoreCase(String salonType);

    @Query("SELECT s FROM Salon s WHERE LOWER(s.name) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(COALESCE(s.address, '')) LIKE LOWER(CONCAT('%', :search, '%'))")
    List<Salon> searchSalons(@Param("search") String search);
}
