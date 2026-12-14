package com.vela.model.response;

import com.vela.entity.Role;
import com.vela.entity.User;
import lombok.*;

import java.time.LocalDateTime;
import java.util.Set;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserResponse {

    private Long userId;
    private Long salonId;
    private String salonName;
    private String email;
    private String countryCode;
    private String phone;
    private String fullName;
    private Set<Role> roles;
    private Role activeRole;
    private String authProvider;
    private String avatarUrl;
    private boolean verified;
    private String licenseNumber;
    private String licenseState;
    private java.time.LocalDate licenseExpiry;
    private String licenseStatus;
    private LocalDateTime licenseVerifiedAt;
    /** Stylist's consultations need approval before signing. */
    private Boolean needsApproval;
    private boolean active;
    private LocalDateTime createdAt;

    public static UserResponse fromEntity(User user) {
        if (user == null) return null;
        return UserResponse.builder()
                .userId(user.getUserId())
                .salonId(user.getSalon() != null ? user.getSalon().getSalonId() : null)
                .salonName(user.getSalon() != null ? user.getSalon().getName() : null)
                .email(user.getEmail())
                .countryCode(user.getCountryCode() != null ? user.getCountryCode() : "+1")
                .phone(user.getPhone())
                .fullName(user.getFullName())
                .roles(user.getRoles())
                .activeRole(user.getActiveRole())
                .authProvider(user.getAuthProvider())
                .avatarUrl(user.getAvatarUrl())
                .verified(user.isVerified())
                .licenseNumber(user.getLicenseNumber())
                .licenseState(user.getLicenseState())
                .licenseExpiry(user.getLicenseExpiry())
                .licenseStatus(user.getLicenseStatus())
                .licenseVerifiedAt(user.getLicenseVerifiedAt())
                .needsApproval(user.isApprovalRequired())
                .active(user.isActive())
                .createdAt(user.getCreatedAt())
                .build();
    }
}
