package com.vela.billing;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionPlanRepository extends JpaRepository<SubscriptionPlan, Long> {
    java.util.List<SubscriptionPlan> findAllByOrderBySortOrderAscIdAsc();
}
