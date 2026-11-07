package com.vela.controller.impl;

import com.vela.controller.ConsultationController;
import com.vela.model.response.ApiResponse;
import com.vela.security.UserPrincipal;
import com.vela.service.ConsultationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class ConsultationControllerImpl implements ConsultationController {

    private final ConsultationService service;

    @Override
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveConsultation(Map<String, Object> caseJson,
                                                                             UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(service.saveConsultation(caseJson, principal), "Consultation saved"));
    }

    @Override
    public ResponseEntity<ApiResponse<Map<String, Object>>> signConsultation(
            String id, com.vela.model.request.ConsultationSignRequest request, UserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest http) {
        String forwarded = http.getHeader("X-Forwarded-For");
        String ip = forwarded != null && !forwarded.isBlank() ? forwarded.split(",")[0].trim() : http.getRemoteAddr();
        String device = http.getHeader("X-Device-Name");
        return ResponseEntity.ok(ApiResponse.ok(
                service.signConsultation(id, request, principal, ip, device), "Consultation signed and locked"));
    }

    @Override
    public ResponseEntity<ApiResponse<Map<String, Object>>> getSignature(String id, UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(service.getSignature(id, principal), "Signature record"));
    }

    @Override
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> addAmendment(
            String id, com.vela.model.request.ConsultationAmendRequest request, UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(service.addAmendment(id, request, principal), "Amendment added"));
    }

    @Override
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> listAmendments(String id, UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(service.listAmendments(id, principal), "Amendments"));
    }

    @Override
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> listConsultations(Long salonId, String clientEmail,
                                                                                    UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(service.listConsultations(salonId, clientEmail, principal),
                "Consultations"));
    }

    @Override
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getChairStations(Long salonId,
                                                                                   UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(service.getChairStations(salonId, principal), "Chair stations"));
    }

    @Override
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveChairStation(int chairNumber, Long salonId,
                                                                             Map<String, Object> stationJson,
                                                                             UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(
                service.saveChairStation(chairNumber, salonId, stationJson, principal), "Chair station saved"));
    }

    @Override
    public ResponseEntity<ApiResponse<Integer>> getChairCount(Long salonId, UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(service.getChairCount(salonId, principal), "Chair count"));
    }

    @Override
    public ResponseEntity<ApiResponse<Integer>> setChairCount(Long salonId, Map<String, Integer> body,
                                                              UserPrincipal principal) {
        Integer count = body != null ? body.get("count") : null;
        if (count == null) throw new IllegalArgumentException("Body must be {\"count\": <number>}");
        return ResponseEntity.ok(ApiResponse.ok(service.setChairCount(salonId, count, principal), "Chair count updated"));
    }
}
