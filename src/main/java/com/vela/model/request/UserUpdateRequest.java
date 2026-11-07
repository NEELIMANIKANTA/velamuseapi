package com.vela.model.request;

import com.vela.entity.Role;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import lombok.*;

import java.util.Set;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserUpdateRequest {

    @Size(min = 2, max = 120, message = "Full name must be between 2 and 120 characters")
    private String fullName;

    @Email(message = "Invalid email format")
    private String email;

    private String countryCode;
    private String phone;

    @Size(min = 6, max = 100, message = "Password must be at least 6 characters")
    private String password;

    private Role activeRole;

    private Set<Role> roles;

    private Boolean active;

    private Boolean verified;

    private Long salonId;

    private String avatarUrl;
}
