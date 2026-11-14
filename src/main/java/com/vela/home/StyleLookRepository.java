package com.vela.home;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StyleLookRepository extends JpaRepository<StyleLook, Long> {

    List<StyleLook> findAllByOrderBySortOrderAscIdDesc();
}
