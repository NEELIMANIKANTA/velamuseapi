package com.vela.service;

import com.vela.entity.AppVersionConfig;
import com.vela.entity.PlatformType;
import com.vela.model.request.AppVersionUpdateRequest;
import com.vela.model.response.AppVersionCheckResponse;

import java.util.List;

public interface AppVersionService {

    AppVersionCheckResponse checkVersion(PlatformType platform, String currentVersion);

    List<AppVersionConfig> getAllConfigs();

    AppVersionConfig getConfig(PlatformType platform);

    AppVersionConfig updateConfig(PlatformType platform, AppVersionUpdateRequest request);
}
