package com.vela.model.request;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Admin update of AI settings. Null fields are left unchanged.
 * For keys: null or blank keeps the current key; set clearGeminiKey / clearOpenAiKey
 * to remove an admin key and fall back to the server default.
 */
@Getter
@Setter
@NoArgsConstructor
public class AiConfigUpdateRequest {
    private String provider;
    private String geminiModel;
    private String openAiModel;
    private Boolean multimodalEnabled;
    private String geminiApiKey;
    private String openAiApiKey;
    private boolean clearGeminiKey;
    private boolean clearOpenAiKey;
    /** null = unchanged */
    private Boolean aiEnabled;
    /** null = unchanged; otherwise the full list of salons where the AI is off */
    private java.util.List<Long> disabledSalonIds;
}
