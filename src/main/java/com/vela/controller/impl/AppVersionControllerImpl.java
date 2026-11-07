package com.vela.controller.impl;

import com.vela.controller.AppVersionController;
import com.vela.entity.AppVersionConfig;
import com.vela.entity.PlatformType;
import com.vela.model.request.AppVersionUpdateRequest;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.AppVersionCheckResponse;
import com.vela.service.AppVersionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Slf4j
@RestController
@RequiredArgsConstructor
public class AppVersionControllerImpl implements AppVersionController {

    private final AppVersionService appVersionService;

    @Override
    public ResponseEntity<ApiResponse<AppVersionCheckResponse>> checkVersion(
            PlatformType platform, String currentVersion) {
        log.info("📱 App version check received: platform={}, currentVersion={}", platform, currentVersion);
        AppVersionCheckResponse response = appVersionService.checkVersion(platform, currentVersion);
        return ResponseEntity.ok(ApiResponse.ok(response, "App version evaluated"));
    }

    @Override
    public ResponseEntity<ApiResponse<List<AppVersionConfig>>> getAllConfigs() {
        return ResponseEntity.ok(ApiResponse.ok(appVersionService.getAllConfigs(), "All platform version configurations"));
    }

    @Override
    public ResponseEntity<ApiResponse<AppVersionConfig>> getConfig(PlatformType platform) {
        return ResponseEntity.ok(ApiResponse.ok(appVersionService.getConfig(platform), "Platform version configuration"));
    }

    @Override
    public ResponseEntity<ApiResponse<AppVersionConfig>> updateConfig(
            PlatformType platform, AppVersionUpdateRequest request) {
        log.info("⚙️ Updating app version config for platform: {}", platform);
        AppVersionConfig updated = appVersionService.updateConfig(platform, request);
        return ResponseEntity.ok(ApiResponse.ok(updated, "Platform version configuration updated successfully"));
    }
}
