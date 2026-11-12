package com.vela.home;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface HomeBannerRepository extends JpaRepository<HomeBanner, Long> {

    List<HomeBanner> findAllByOrderBySortOrderAscIdAsc();
}
