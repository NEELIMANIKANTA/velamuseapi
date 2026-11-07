package com.vela.repository;

import com.vela.entity.User;
import com.vela.entity.UserDevice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserDeviceRepository extends JpaRepository<UserDevice, Long> {

    Optional<UserDevice> findByUserAndDeviceUniqueId(User user, String deviceUniqueId);

    List<UserDevice> findByUserOrderByLastLoginAtDesc(User user);

    List<UserDevice> findByUser_UserIdOrderByLastLoginAtDesc(Long userId);

    long countByUser(User user);

    long countByUser_UserId(Long userId);

    void deleteByUserAndDeviceUniqueId(User user, String deviceUniqueId);
}
