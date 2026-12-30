package com.vela.model.request;

import com.vela.entity.Role;
import jakarta.validation.constraints.NotNull;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SwitchRoleRequest {

    @NotNull(message = "Target role is required")
    private Role targetRole;

    /** Admins only: the named role to look at the app as (for example "Instructor"). Empty means the plain role. */
    private Long customRoleId;
}
