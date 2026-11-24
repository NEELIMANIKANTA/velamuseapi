package com.vela.model.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SalonUpdateRequest {

    @NotBlank(message = "Studio branch name is required")
    @Size(min = 2, max = 150, message = "Name must be between 2 and 150 characters")
    private String name;

    private String salonType;
    private String address;
    private String phone;
    /** Studio photo: "/catalog/images/{id}" or an https link; empty text removes it, null keeps it. */
    private String imageUrl;
    private Double latitude;
    private Double longitude;
    /** IANA time zone, e.g. America/Chicago. Defaults to America/New_York. */
    private String timeZone;
    private Boolean active;
}
