package com.vela.model.request;

import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AppVersionUpdateRequest {

    private String latestVersion;
    private String minSupportedVersion;
    private Boolean forceUpdate;
    private Boolean maintenanceMode;
    private String maintenanceTitle;
    private String maintenanceMessage;
    private String updateTitle;
    private String updateMessage;
    private String updateUrl;
}
