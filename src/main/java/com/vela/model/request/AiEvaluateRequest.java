package com.vela.model.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/** Consultation evaluation: the prompt built by the app plus up to 3 base64 JPEG photos. */
@Getter
@Setter
@NoArgsConstructor
public class AiEvaluateRequest {

    @NotBlank
    @Size(max = 30000)
    private String prompt;

    @Size(max = 3)
    private List<String> images = new ArrayList<>();

    /**
     * The client agreed to their photos being sent to the AI provider. Without it, photos
     * are dropped on the server (safe default, also for older app versions).
     */
    private boolean photoConsent;

    /** Required for students: the consultation a supervisor approved. */
    private String consultationId;
    /** The consultation's salon, for the per-salon AI switch (defaults to the caller's salon). */
    private Long salonId;
}
