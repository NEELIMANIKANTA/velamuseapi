package com.vela.model.request;

import com.vela.entity.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.*;

import java.util.Set;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RegisterRequest {

    @NotBlank(message = "Full name is required")
    @Size(min = 2, max = 120, message = "Full name must be between 2 and 120 characters")
    private String fullName;

    @NotBlank(message = "Email is required")
    @Email(message = "Invalid email format")
    private String email;

    private String countryCode;
    private String phone;

    @NotBlank(message = "Password is required")
    @Size(min = 6, max = 100, message = "Password must be at least 6 characters")
    private String password;

    // Supports single role specification
    private Role role;

    // Supports assigning multiple or all roles to one user
    private Set<Role> roles;

    private Long salonId;

    // Device Information
    private String deviceUniqueId;
    private String deviceName;
    private String deviceModel;
    private String deviceType;
    private String osVersion;
    private String appVersion;
}
