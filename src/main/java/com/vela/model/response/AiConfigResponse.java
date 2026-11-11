package com.vela.model.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** AI settings as seen by the app. Never contains the keys themselves. */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AiConfigResponse {
    private String provider;
    private String geminiModel;
    private String openAiModel;
    private boolean multimodalEnabled;
    private boolean hasGeminiKey;
    private boolean hasOpenAiKey;
    /** "admin" (set in the app), "server" (secrets.properties) or "none" */
    private String geminiKeySource;
    private String openAiKeySource;
    /** Admin switch for the whole platform (staff write the analysis themselves when off). */
    private boolean aiEnabled;
    /** Salons where the AI is off even though it is on platform-wide. */
    private java.util.List<Long> disabledSalonIds;
}
