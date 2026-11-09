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

    @NotBlank(message = "OAuth provider is required (GOOGLE or APPLE)")
    private String provider;

    /** Google ID token from the sign-in SDK. Required: the server verifies it and takes
     *  the email / provider id from the token, not from the fields below. */
    private String idToken;

    private String providerId;

    @Email(message = "Invalid email format")
    private String email;

    /** Apple only: the random string whose SHA-256 the app put in the sign-in request (replay protection). */
    private String nonce;
    /** Apple only: one-time code, swapped for a refresh token so it can be revoked on account deletion. */
    private String authorizationCode;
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
