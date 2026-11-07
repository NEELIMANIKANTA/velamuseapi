package com.vela.catalog;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ServiceOfferingRepository extends JpaRepository<ServiceOffering, Long> {

    /** A salon's own services plus the ones offered everywhere (salonId null). */
    List<ServiceOffering> findBySalonIdOrSalonIdIsNullOrderByCategoryAscNameAsc(Long salonId);

    List<ServiceOffering> findAllByOrderByCategoryAscNameAsc();

    long countByCategoryIgnoreCase(String category);
}
