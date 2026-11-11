package com.vela.controller;

import com.vela.model.request.AiConfigUpdateRequest;
import com.vela.model.request.AiEvaluateRequest;
import com.vela.model.request.AiTestRequest;
import com.vela.model.response.AiConfigResponse;
import com.vela.model.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RequestMapping("/api/v1/ai")
public interface AiController {

    /** Can the consultation AI run for this salon? Staff write the analysis themselves when it can't. */
    @GetMapping("/status")
    @PreAuthorize("isAuthenticated()")
    ResponseEntity<ApiResponse<Map<String, Object>>> status(@RequestParam(value = "salonId", required = false) Long salonId);

    @GetMapping("/config")
    @PreAuthorize("isAuthenticated()")
    ResponseEntity<ApiResponse<AiConfigResponse>> getConfig();

    @PutMapping("/config")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    ResponseEntity<ApiResponse<AiConfigResponse>> updateConfig(@RequestBody AiConfigUpdateRequest request);

    @PostMapping("/test")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    ResponseEntity<ApiResponse<Map<String, Object>>> testConnection(@RequestBody AiTestRequest request);

    @PostMapping("/consultation/evaluate")
    @PreAuthorize("hasAnyAuthority('ROLE_STYLIST', 'ROLE_MANAGER', 'ROLE_ADMIN', 'ROLE_STUDENT')")
    ResponseEntity<ApiResponse<Map<String, Object>>> evaluateConsultation(@Valid @RequestBody AiEvaluateRequest request);
}
