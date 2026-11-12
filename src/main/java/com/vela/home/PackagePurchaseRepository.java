package com.vela.home;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PackagePurchaseRepository extends JpaRepository<PackagePurchase, Long> {

    List<PackagePurchase> findByClientUserIdOrderByIdDesc(Long clientUserId);

    boolean existsByPackageId(Long packageId);

    List<PackagePurchase> findByPackageIdOrderByIdDesc(Long packageId);
}
