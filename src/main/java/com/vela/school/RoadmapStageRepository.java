package com.vela.school;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RoadmapStageRepository extends JpaRepository<RoadmapStage, Long> {

    List<RoadmapStage> findBySalonIdOrderBySortOrderAscIdAsc(Long salonId);
}
