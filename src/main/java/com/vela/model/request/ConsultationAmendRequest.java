package com.vela.model.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.Map;

@Getter
@Setter
@NoArgsConstructor
public class ConsultationAmendRequest {

    @NotBlank
    @Size(max = 500)
    private String reason;

    /** Fields being corrected and their new values. */
    private Map<String, Object> changes;
}
