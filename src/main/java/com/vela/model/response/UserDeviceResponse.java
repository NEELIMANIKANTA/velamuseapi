package com.vela.model.response;

import com.vela.entity.UserDevice;
import lombok.*;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserDeviceResponse {

    private Long deviceId;
    private Long userId;
    private String deviceUniqueId;
    private String deviceName;
    private String deviceModel;
    private String deviceType;
    private String osVersion;
    private String appVersion;
    private String ipAddress;
    private Boolean active;
    private LocalDateTime lastLoginAt;
    private LocalDateTime createdAt;

    public static UserDeviceResponse fromEntity(UserDevice device) {
        if (device == null) return null;
        return UserDeviceResponse.builder()
                .deviceId(device.getDeviceId())
                .userId(device.getUser() != null ? device.getUser().getUserId() : null)
                .deviceUniqueId(device.getDeviceUniqueId())
                .deviceName(device.getDeviceName())
                .deviceModel(device.getDeviceModel())
                .deviceType(device.getDeviceType())
                .osVersion(device.getOsVersion())
                .appVersion(device.getAppVersion())
                .ipAddress(device.getIpAddress())
                .active(device.getActive())
                .lastLoginAt(device.getLastLoginAt())
                .createdAt(device.getCreatedAt())
                .build();
    }
}
