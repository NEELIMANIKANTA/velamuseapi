package com.vela.controller.impl;

import com.vela.controller.AiController;
import com.vela.model.request.AiConfigUpdateRequest;
import com.vela.model.request.AiEvaluateRequest;
import com.vela.model.request.AiTestRequest;
import com.vela.model.response.AiConfigResponse;
import com.vela.model.response.ApiResponse;
import com.vela.service.AiService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequiredArgsConstructor
public class AiControllerImpl implements AiController {

    private final AiService aiService;

    @Override
    public ResponseEntity<ApiResponse<Map<String, Object>>> status(Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(aiService.status(salonId), "AI status"));
    }

    @Override
    public ResponseEntity<ApiResponse<AiConfigResponse>> getConfig() {
        return ResponseEntity.ok(ApiResponse.ok(aiService.getConfig(), "AI configuration"));
    }

    @Override
    public ResponseEntity<ApiResponse<AiConfigResponse>> updateConfig(AiConfigUpdateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(aiService.updateConfig(request), "AI configuration updated"));
    }

    @Override
    public ResponseEntity<ApiResponse<Map<String, Object>>> testConnection(AiTestRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(aiService.testConnection(request), "AI connection test"));
    }

    @Override
    public ResponseEntity<ApiResponse<Map<String, Object>>> evaluateConsultation(AiEvaluateRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(aiService.evaluateConsultation(request), "Consultation evaluated"));
    }
}
