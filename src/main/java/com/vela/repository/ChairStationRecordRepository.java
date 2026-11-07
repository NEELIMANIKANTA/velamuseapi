package com.vela.repository;

import com.vela.entity.ChairStationRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ChairStationRecordRepository extends JpaRepository<ChairStationRecord, Long> {

    List<ChairStationRecord> findBySalonIdOrderByChairNumberAsc(Long salonId);

    Optional<ChairStationRecord> findBySalonIdAndChairNumber(Long salonId, Integer chairNumber);
}
