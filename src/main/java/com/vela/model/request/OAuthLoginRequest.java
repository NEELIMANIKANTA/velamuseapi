package com.vela.model.request;

import com.vela.entity.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

import java.util.Set;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OAuthLoginRequest {

    @NotBlank(message = "OAuth provider is required (e.g. GOOGLE)")
    private String provider;

    /** Google ID token from the sign-in SDK. Required: the server verifies it and takes
     *  the email / provider id from the token, not from the fields below. */
    private String idToken;

    @NotBlank(message = "Provider user ID is required")
    private String providerId;

    @NotBlank(message = "Email is required")
    @Email(message = "Invalid email format")
    private String email;

    @NotBlank(message = "Full name is required")
    private String fullName;

    private String avatarUrl;

    private String countryCode;
    private String phone;

    private Long salonId;

    // Single role selection during signup (e.g. ROLE_CLIENT, ROLE_STYLIST, ROLE_STUDENT)
    private Role role;

    // Multiple roles selection during signup
    private Set<Role> roles;

    // Backward-compatibility alias
    private Set<Role> initialRoles;

    // Device Information
    private String deviceUniqueId;
    private String deviceName;
    private String deviceModel;
    private String deviceType;
    private String osVersion;
    private String appVersion;
}
