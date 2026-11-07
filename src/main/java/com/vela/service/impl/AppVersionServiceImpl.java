package com.vela.service.impl;

import com.vela.entity.AppVersionConfig;
import com.vela.entity.PlatformType;
import com.vela.entity.UpdateType;
import com.vela.model.request.AppVersionUpdateRequest;
import com.vela.model.response.AppVersionCheckResponse;
import com.vela.repository.AppVersionConfigRepository;
import com.vela.service.AppVersionService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class AppVersionServiceImpl implements AppVersionService {

    private final AppVersionConfigRepository repository;

    @PostConstruct
    public void initDefaults() {
        // Initialize default configs for Android and iOS if absent
        initPlatformDefault(
                PlatformType.ANDROID,
                "1.0.0",
                "1.0.0",
                "https://play.google.com/store/apps/details?id=com.velamuse.app",
                "Update Vela Muse",
                "A newer version of Vela Muse is available on Google Play with enhanced features."
        );
        initPlatformDefault(
                PlatformType.IOS,
                "1.0.0",
                "1.0.0",
                "https://apps.apple.com/app/vela-muse/id000000000",
                "Update Vela Muse",
                "A newer version of Vela Muse is available on the App Store with enhanced features."
        );
        initPlatformDefault(
                PlatformType.WINDOWS,
                "1.0.0",
                "1.0.0",
                "https://velamuse.com/download/windows",
                "Update Vela Muse Desktop",
                "A newer desktop update is available."
        );
    }

    private void initPlatformDefault(PlatformType platform, String latest, String minSupported,
                                    String url, String updateTitle, String updateMessage) {
        if (repository.findByPlatform(platform).isEmpty()) {
            AppVersionConfig config = AppVersionConfig.builder()
                    .platform(platform)
                    .latestVersion(latest)
                    .minSupportedVersion(minSupported)
                    .forceUpdate(false)
                    .maintenanceMode(false)
                    .maintenanceTitle("Scheduled Atelier Maintenance")
                    .maintenanceMessage("Vela Muse systems are undergoing scheduled maintenance. Please check back shortly.")
                    .updateTitle(updateTitle)
                    .updateMessage(updateMessage)
                    .updateUrl(url)
                    .build();
            repository.save(config);
            log.info("Initialized default version config for platform: {}", platform);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public AppVersionCheckResponse checkVersion(PlatformType platform, String currentVersion) {
        AppVersionConfig config = repository.findByPlatform(platform)
                .orElseGet(() -> AppVersionConfig.builder()
                        .platform(platform)
                        .latestVersion("1.0.0")
                        .minSupportedVersion("1.0.0")
                        .forceUpdate(false)
                        .maintenanceMode(false)
                        .maintenanceTitle("Platform Maintenance")
                        .maintenanceMessage("Service is currently undergoing maintenance.")
                        .updateTitle("App Update")
                        .updateMessage("An update is available.")
                        .updateUrl("https://velamuse.com")
                        .build()
                );

        // 1. Maintenance Mode has highest priority
        if (Boolean.TRUE.equals(config.getMaintenanceMode())) {
            return AppVersionCheckResponse.builder()
                    .platform(platform)
                    .updateType(UpdateType.MAINTENANCE)
                    .updateRequired(true)
                    .maintenanceMode(true)
                    .maintenanceTitle(config.getMaintenanceTitle() != null ? config.getMaintenanceTitle() : "Atelier Maintenance")
                    .maintenanceMessage(config.getMaintenanceMessage() != null ? config.getMaintenanceMessage() : "Under scheduled maintenance.")
                    .latestVersion(config.getLatestVersion())
                    .minSupportedVersion(config.getMinSupportedVersion())
                    .currentVersion(currentVersion)
                    .updateTitle(config.getUpdateTitle())
                    .updateMessage(config.getUpdateMessage())
                    .updateUrl(config.getUpdateUrl())
                    .build();
        }

        int cmpMin = compareVersions(currentVersion, config.getMinSupportedVersion());
        int cmpLatest = compareVersions(currentVersion, config.getLatestVersion());

        // 2. Determine Force Update vs Normal Update:
        // If forceUpdate is explicitly FALSE, it is NEVER a force update.
        // It is only a force update if forceUpdate is explicitly TRUE (and client < latestVersion),
        // or if client < minSupportedVersion when forceUpdate is not FALSE.
        boolean isForced = false;
        if (Boolean.TRUE.equals(config.getForceUpdate())) {
            isForced = (cmpLatest < 0);
        } else if (Boolean.FALSE.equals(config.getForceUpdate())) {
            isForced = false;
        } else if (cmpMin < 0) {
            isForced = true;
        }

        if (isForced) {
            return AppVersionCheckResponse.builder()
                    .platform(platform)
                    .updateType(UpdateType.FORCE_UPDATE)
                    .updateRequired(true)
                    .forceUpdate(true)
                    .maintenanceMode(false)
                    .latestVersion(config.getLatestVersion())
                    .minSupportedVersion(config.getMinSupportedVersion())
                    .currentVersion(currentVersion)
                    .updateTitle(config.getUpdateTitle() != null ? config.getUpdateTitle() : "Critical Update Required")
                    .updateMessage(config.getUpdateMessage() != null ? config.getUpdateMessage() : "Please update to continue using Vela Muse.")
                    .updateUrl(config.getUpdateUrl())
                    .build();
        }

        // 3. Normal / Optional Update: client is supported, but a newer version is released
        if (cmpLatest < 0) {
            return AppVersionCheckResponse.builder()
                    .platform(platform)
                    .updateType(UpdateType.NORMAL_UPDATE)
                    .updateRequired(false)
                    .forceUpdate(false)
                    .maintenanceMode(false)
                    .latestVersion(config.getLatestVersion())
                    .minSupportedVersion(config.getMinSupportedVersion())
                    .currentVersion(currentVersion)
                    .updateTitle(config.getUpdateTitle() != null ? config.getUpdateTitle() : "Update Available")
                    .updateMessage(config.getUpdateMessage() != null ? config.getUpdateMessage() : "A new version of Vela Muse is available.")
                    .updateUrl(config.getUpdateUrl())
                    .build();
        }

        // 4. No Update required: up-to-date
        return AppVersionCheckResponse.builder()
                .platform(platform)
                .updateType(UpdateType.NO_UPDATE)
                .updateRequired(false)
                .forceUpdate(false)
                .maintenanceMode(false)
                .latestVersion(config.getLatestVersion())
                .minSupportedVersion(config.getMinSupportedVersion())
                .currentVersion(currentVersion)
                .updateTitle("Up to date")
                .updateMessage("Your app version is current.")
                .updateUrl(config.getUpdateUrl())
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public List<AppVersionConfig> getAllConfigs() {
        return repository.findAll();
    }

    @Override
    @Transactional(readOnly = true)
    public AppVersionConfig getConfig(PlatformType platform) {
        return repository.findByPlatform(platform)
                .orElseThrow(() -> new RuntimeException("Version configuration not found for platform: " + platform));
    }

    @Override
    @Transactional
    public AppVersionConfig updateConfig(PlatformType platform, AppVersionUpdateRequest request) {
        AppVersionConfig config = repository.findByPlatform(platform)
                .orElseGet(() -> AppVersionConfig.builder()
                        .platform(platform)
                        .latestVersion("1.0.0")
                        .minSupportedVersion("1.0.0")
                        .build()
                );

        if (request.getLatestVersion() != null) config.setLatestVersion(request.getLatestVersion());
        if (request.getMinSupportedVersion() != null) config.setMinSupportedVersion(request.getMinSupportedVersion());
        if (request.getForceUpdate() != null) config.setForceUpdate(request.getForceUpdate());
        if (request.getMaintenanceMode() != null) config.setMaintenanceMode(request.getMaintenanceMode());
        if (request.getMaintenanceTitle() != null) config.setMaintenanceTitle(request.getMaintenanceTitle());
        if (request.getMaintenanceMessage() != null) config.setMaintenanceMessage(request.getMaintenanceMessage());
        if (request.getUpdateTitle() != null) config.setUpdateTitle(request.getUpdateTitle());
        if (request.getUpdateMessage() != null) config.setUpdateMessage(request.getUpdateMessage());
        if (request.getUpdateUrl() != null) config.setUpdateUrl(request.getUpdateUrl());

        return repository.save(config);
    }

    /**
     * Compares two semantic version strings (e.g., "1.2.0" vs "1.2.1").
     * Returns < 0 if v1 < v2, 0 if v1 == v2, > 0 if v1 > v2.
     */
    public static int compareVersions(String v1, String v2) {
        if (v1 == null) v1 = "0.0.0";
        if (v2 == null) v2 = "0.0.0";

        // Strip any build metadata like "+1" or "-SNAPSHOT"
        String clean1 = v1.split("[+-]")[0].trim();
        String clean2 = v2.split("[+-]")[0].trim();

        String[] parts1 = clean1.split("\\.");
        String[] parts2 = clean2.split("\\.");

        int maxLen = Math.max(parts1.length, parts2.length);
        for (int i = 0; i < maxLen; i++) {
            int num1 = (i < parts1.length) ? parseSegment(parts1[i]) : 0;
            int num2 = (i < parts2.length) ? parseSegment(parts2[i]) : 0;
            if (num1 != num2) {
                return Integer.compare(num1, num2);
            }
        }
        return 0;
    }

    private static int parseSegment(String part) {
        try {
            return Integer.parseInt(part.replaceAll("\\D", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
