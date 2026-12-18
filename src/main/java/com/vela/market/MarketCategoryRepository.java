package com.vela.market;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.*;

public interface MarketCategoryRepository extends JpaRepository<MarketCategory, Long> {
    List<MarketCategory> findAllByOrderBySortOrderAscIdAsc();
}
