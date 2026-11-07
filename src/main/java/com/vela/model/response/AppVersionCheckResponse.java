package com.vela.model.response;

import com.vela.entity.PlatformType;
import com.vela.entity.UpdateType;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AppVersionCheckResponse {

    private PlatformType platform;
    private UpdateType updateType;
    private boolean updateRequired;
    private boolean forceUpdate;
    private boolean maintenanceMode;
    private String maintenanceTitle;
    private String maintenanceMessage;
    private String latestVersion;
    private String minSupportedVersion;
    private String currentVersion;
    private String updateTitle;
    private String updateMessage;
    private String updateUrl;
}
