package com.vela.devicelock;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DeviceUnlockKeyRepository extends JpaRepository<DeviceUnlockKey, Long> {

    Optional<DeviceUnlockKey> findByKeyHash(String keyHash);

    List<DeviceUnlockKey> findByUserIdAndDeviceUniqueId(Long userId, String deviceUniqueId);

    List<DeviceUnlockKey> findByUserId(Long userId);
}
