package com.vela.model.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.Map;

/** Client + stylist sign the agreed plan. The caller (logged in) is the professional signer. */
@Getter
@Setter
@NoArgsConstructor
public class ConsultationSignRequest {

    /** The full consultation case as the app has it at signing time. */
    @NotNull
    private Map<String, Object> consultation;

    @NotBlank
    @Size(max = 150)
    private String clientSignerName;

    /** Base64 PNG of the client's drawn signature. */
    @NotBlank
    private String clientSignature;

    /** Base64 PNG of the stylist's drawn signature. */
    @NotBlank
    private String stylistSignature;

    /** Client agreed to the service plan, risks and maintenance. */
    private boolean planConsent;

    /** Client agreed to sign electronically (ESIGN Act consent). */
    private boolean esignConsent;

    /**
     * The student (or a stylist whose work needs approval) confirms they went through the approved
     * plan with the client. Required for them; ignored for everyone else.
     */
    private boolean performerConfirmed;

    /** Client allowed photos to be sent to the AI provider. */
    private boolean photoConsent;

    @NotBlank
    @Size(max = 40)
    private String consentVersion;
}
