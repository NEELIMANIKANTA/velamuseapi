package com.vela.service;

import com.vela.model.request.AiConfigUpdateRequest;
import com.vela.model.request.AiEvaluateRequest;
import com.vela.model.request.AiTestRequest;
import com.vela.model.response.AiConfigResponse;

import java.util.Map;

public interface AiService {

    AiConfigResponse getConfig();

    AiConfigResponse updateConfig(AiConfigUpdateRequest request);

    /** Returns {"success": bool, "message": String}. */
    Map<String, Object> testConnection(AiTestRequest request);

    /** Sends the consultation prompt to the active provider and returns the model's JSON answer. */
    Map<String, Object> evaluateConsultation(AiEvaluateRequest request);

    /** Whether the consultation AI can run for this salon (enabled, reason, message). */
    Map<String, Object> status(Long salonId);
}
