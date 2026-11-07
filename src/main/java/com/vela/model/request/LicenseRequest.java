package com.vela.model.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

/** A stylist's state cosmetology license. */
@Getter
@Setter
@NoArgsConstructor
public class LicenseRequest {

    @NotBlank
    @Pattern(regexp = "[A-Za-z0-9-]{3,40}", message = "License number: 3-40 letters, digits or dashes")
    private String licenseNumber;

    @NotBlank
    @Pattern(regexp = "[A-Za-z]{2}", message = "Use the two-letter state code, e.g. NY")
    private String licenseState;

    @NotNull
    private LocalDate licenseExpiry;
}
