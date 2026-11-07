package com.vela.controller;

import com.vela.entity.AppVersionConfig;
import com.vela.entity.PlatformType;
import com.vela.model.request.AppVersionUpdateRequest;
import com.vela.model.response.ApiResponse;
import com.vela.model.response.AppVersionCheckResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RequestMapping("/api/v1/app")
public interface AppVersionController {

    @GetMapping("/version-check")
    ResponseEntity<ApiResponse<AppVersionCheckResponse>> checkVersion(
            @RequestParam(name = "platform", defaultValue = "ANDROID") PlatformType platform,
            @RequestParam(name = "currentVersion", defaultValue = "1.0.0") String currentVersion
    );

    @GetMapping("/versions")
    ResponseEntity<ApiResponse<List<AppVersionConfig>>> getAllConfigs();

    @GetMapping("/versions/{platform}")
    ResponseEntity<ApiResponse<AppVersionConfig>> getConfig(@PathVariable("platform") PlatformType platform);

    @PutMapping("/versions/{platform}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    ResponseEntity<ApiResponse<AppVersionConfig>> updateConfig(
            @PathVariable("platform") PlatformType platform,
            @RequestBody AppVersionUpdateRequest request
    );
}
