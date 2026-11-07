package com.vela.model.response;

import lombok.*;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserDeviceListResponse {

    private Long userId;
    private long totalDevices;
    private List<UserDeviceResponse> devices;
}
