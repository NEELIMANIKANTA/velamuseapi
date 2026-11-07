package com.vela.service;

import com.vela.entity.User;
import com.vela.entity.UserDevice;
import com.vela.model.response.UserDeviceListResponse;

public interface UserDeviceService {

    UserDevice recordDeviceLogin(User user,
                                 String deviceUniqueId,
                                 String deviceName,
                                 String deviceModel,
                                 String deviceType,
                                 String osVersion,
                                 String appVersion,
                                 String ipAddress,
                                 String userAgent);

    UserDeviceListResponse getUserDevices(Long userId);

    UserDeviceListResponse getMyDevices(String userEmail);

    void deactivateDevice(String userEmail, Long deviceId);
}
