package com.vela.model.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SalonCreateRequest {

    @NotBlank(message = "Studio branch name is required")
    @Size(min = 2, max = 150, message = "Name must be between 2 and 150 characters")
    private String name;

    @Builder.Default
    private String salonType = "SALON"; // SALON, ACADEMY, HYBRID

    private String address;
    private String phone;
    /** Studio photo: "/catalog/images/{id}" or an https link. */
    private String imageUrl;
    private Double latitude;
    private Double longitude;
    /** IANA time zone, e.g. America/Chicago. Defaults to America/New_York. */
    private String timeZone;

    @Builder.Default
    private Boolean active = true;
}
