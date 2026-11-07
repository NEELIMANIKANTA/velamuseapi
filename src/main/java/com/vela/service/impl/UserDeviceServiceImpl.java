package com.vela.service.impl;

import com.vela.entity.User;
import com.vela.entity.UserDevice;
import com.vela.model.response.UserDeviceListResponse;
import com.vela.model.response.UserDeviceResponse;
import com.vela.repository.UserDeviceRepository;
import com.vela.repository.UserRepository;
import com.vela.service.UserDeviceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class UserDeviceServiceImpl implements UserDeviceService {

    private final UserDeviceRepository userDeviceRepository;
    private final UserRepository userRepository;

    @Override
    @Transactional
    public UserDevice recordDeviceLogin(User user,
                                         String deviceUniqueId,
                                         String deviceName,
                                         String deviceModel,
                                         String deviceType,
                                         String osVersion,
                                         String appVersion,
                                         String ipAddress,
                                         String userAgent) {
        if (user == null) {
            return null;
        }

        String finalDeviceId = (deviceUniqueId != null && !deviceUniqueId.isBlank())
                ? deviceUniqueId.trim()
                : "DEV-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        try {
            UserDevice existing = userDeviceRepository.findByUserAndDeviceUniqueId(user, finalDeviceId).orElse(null);

            if (existing != null) {
                if (deviceName != null && !deviceName.isBlank()) existing.setDeviceName(deviceName.trim());
                if (deviceModel != null && !deviceModel.isBlank()) existing.setDeviceModel(deviceModel.trim());
                if (deviceType != null && !deviceType.isBlank()) existing.setDeviceType(deviceType.trim().toUpperCase());
                if (osVersion != null && !osVersion.isBlank()) existing.setOsVersion(osVersion.trim());
                if (appVersion != null && !appVersion.isBlank()) existing.setAppVersion(appVersion.trim());
                if (ipAddress != null && !ipAddress.isBlank()) existing.setIpAddress(ipAddress.trim());
                if (userAgent != null && !userAgent.isBlank()) existing.setUserAgent(userAgent.trim());
                existing.setActive(true);
                existing.setLastLoginAt(LocalDateTime.now());
                log.info("📱 [DEVICE LOGIN UPDATED] User ID: {} | Device: {} | Model: {} | IP: {}",
                        user.getUserId(), existing.getDeviceName(), existing.getDeviceModel(), ipAddress);
                return userDeviceRepository.save(existing);
            } else {
                UserDevice newDevice = UserDevice.builder()
                        .user(user)
                        .deviceUniqueId(finalDeviceId)
                        .deviceName(deviceName != null && !deviceName.isBlank() ? deviceName.trim() : "Primary Device")
                        .deviceModel(deviceModel != null && !deviceModel.isBlank() ? deviceModel.trim() : "Mobile/Client")
                        .deviceType(deviceType != null && !deviceType.isBlank() ? deviceType.trim().toUpperCase() : "ANDROID")
                        .osVersion(osVersion != null && !osVersion.isBlank() ? osVersion.trim() : "Unknown OS")
                        .appVersion(appVersion != null && !appVersion.isBlank() ? appVersion.trim() : "1.0.0")
                        .ipAddress(ipAddress)
                        .userAgent(userAgent)
                        .active(true)
                        .lastLoginAt(LocalDateTime.now())
                        .build();
                log.info("📱 [NEW DEVICE REGISTERED] User ID: {} | Device: {} | Model: {} | UniqueId: {}",
                        user.getUserId(), newDevice.getDeviceName(), newDevice.getDeviceModel(), finalDeviceId);
                return userDeviceRepository.save(newDevice);
            }
        } catch (Exception e) {
            log.error("⚠️ Failed to record device login for user {}: {}", user.getUserId(), e.getMessage());
            return null;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public UserDeviceListResponse getUserDevices(Long userId) {
        List<UserDevice> devices = userDeviceRepository.findByUser_UserIdOrderByLastLoginAtDesc(userId);
        List<UserDeviceResponse> dtos = devices.stream()
                .map(UserDeviceResponse::fromEntity)
                .collect(Collectors.toList());

        return UserDeviceListResponse.builder()
                .userId(userId)
                .totalDevices(dtos.size())
                .devices(dtos)
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public UserDeviceListResponse getMyDevices(String userEmail) {
        User user = userRepository.findByEmail(userEmail != null ? userEmail.trim().toLowerCase() : "")
                .orElse(null);
        if (user == null) {
            return UserDeviceListResponse.builder()
                    .totalDevices(0)
                    .devices(List.of())
                    .build();
        }

        return getUserDevices(user.getUserId());
    }

    @Override
    @Transactional
    public void deactivateDevice(String userEmail, Long deviceId) {
        User user = userRepository.findByEmail(userEmail != null ? userEmail.trim().toLowerCase() : "")
                .orElse(null);
        if (user == null || deviceId == null) return;

        userDeviceRepository.findById(deviceId).ifPresent(d -> {
            if (d.getUser() != null && d.getUser().getUserId().equals(user.getUserId())) {
                d.setActive(false);
                userDeviceRepository.save(d);
                log.info("🔒 [DEVICE DEACTIVATED] User ID: {} | Device ID: {}", user.getUserId(), deviceId);
            }
        });
    }
}
