package com.vela.model.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LoginRequest {

    @NotBlank(message = "Email is required")
    @Email(message = "Invalid email format")
    private String email;

    @NotBlank(message = "Password is required")
    private String password;

    // Device Information
    private String deviceUniqueId;
    private String deviceName;
    private String deviceModel;
    private String deviceType;
    private String osVersion;
    private String appVersion;
}
