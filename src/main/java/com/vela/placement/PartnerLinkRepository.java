package com.vela.placement;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PartnerLinkRepository extends JpaRepository<PartnerLink, Long> {

    Optional<PartnerLink> findBySchoolIdAndSalonId(Long schoolId, Long salonId);

    List<PartnerLink> findBySchoolIdOrSalonIdOrderByIdDesc(Long schoolId, Long salonId);

    List<PartnerLink> findAllByOrderByIdDesc();
}
