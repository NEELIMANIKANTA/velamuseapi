package com.vela.repository;

import com.vela.entity.AppVersionConfig;
import com.vela.entity.PlatformType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AppVersionConfigRepository extends JpaRepository<AppVersionConfig, Long> {
    Optional<AppVersionConfig> findByPlatform(PlatformType platform);
}
