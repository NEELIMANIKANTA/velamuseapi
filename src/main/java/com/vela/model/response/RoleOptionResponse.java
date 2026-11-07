package com.vela.model.response;

import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RoleOptionResponse {

    private String role;
    private String name;
    private String description;
}
