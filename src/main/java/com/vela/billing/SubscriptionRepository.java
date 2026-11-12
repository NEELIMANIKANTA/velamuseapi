package com.vela.billing;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionRepository extends JpaRepository<Subscription, Long> {
    java.util.List<Subscription> findByOwnerUserIdOrderByIdDesc(Long ownerUserId);

    java.util.List<Subscription> findBySalonIdAndAudienceOrderByIdDesc(Long salonId, SubscriptionPlan.Audience audience);

    java.util.Optional<Subscription> findFirstByStripeSubscriptionId(String stripeSubscriptionId);

    java.util.List<Subscription> findAllByOrderByIdDesc();

    java.util.List<Subscription> findByOwnerUserIdAndAudience(Long ownerUserId, SubscriptionPlan.Audience audience);
}
