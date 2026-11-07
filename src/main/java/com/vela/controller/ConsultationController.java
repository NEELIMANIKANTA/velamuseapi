package com.vela.controller;

import com.vela.model.response.ApiResponse;
import com.vela.security.UserPrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Consultation history and the live chair board. Fine-grained access is enforced in ConsultationService. */
@RequestMapping("/api/v1/consultations")
@PreAuthorize("isAuthenticated()")
public interface ConsultationController {

    @PostMapping
    ResponseEntity<ApiResponse<Map<String, Object>>> saveConsultation(
            @RequestBody Map<String, Object> caseJson,
            @AuthenticationPrincipal UserPrincipal principal);

    /** Client + professional e-sign; the agreed plan is locked afterwards. */
    @PostMapping("/{id}/sign")
    ResponseEntity<ApiResponse<Map<String, Object>>> signConsultation(
            @PathVariable("id") String id,
            @jakarta.validation.Valid @RequestBody com.vela.model.request.ConsultationSignRequest request,
            @AuthenticationPrincipal UserPrincipal principal,
            jakarta.servlet.http.HttpServletRequest http);

    @GetMapping("/{id}/signature")
    ResponseEntity<ApiResponse<Map<String, Object>>> getSignature(
            @PathVariable("id") String id,
            @AuthenticationPrincipal UserPrincipal principal);

    @PostMapping("/{id}/amendments")
    ResponseEntity<ApiResponse<List<Map<String, Object>>>> addAmendment(
            @PathVariable("id") String id,
            @jakarta.validation.Valid @RequestBody com.vela.model.request.ConsultationAmendRequest request,
            @AuthenticationPrincipal UserPrincipal principal);

    @GetMapping("/{id}/amendments")
    ResponseEntity<ApiResponse<List<Map<String, Object>>>> listAmendments(
            @PathVariable("id") String id,
            @AuthenticationPrincipal UserPrincipal principal);

    /** Student asks for approval; body is the consultation as it stands. */
    @PostMapping("/{id}/supervision")
    ResponseEntity<ApiResponse<Map<String, Object>>> requestSupervision(
            @PathVariable("id") String id,
            @RequestBody Map<String, Object> caseJson,
            @AuthenticationPrincipal UserPrincipal principal);

    @GetMapping("/{id}/supervision")
    ResponseEntity<ApiResponse<Map<String, Object>>> getSupervision(
            @PathVariable("id") String id,
            @AuthenticationPrincipal UserPrincipal principal);

    @GetMapping("/supervision/pending")
    ResponseEntity<ApiResponse<List<Map<String, Object>>>> pendingSupervision(
            @AuthenticationPrincipal UserPrincipal principal);

    /** body: {"approve": true|false, "note": "..."} (note required when rejecting) */
    @PostMapping("/{id}/supervision/decision")
    ResponseEntity<ApiResponse<Map<String, Object>>> decideSupervision(
            @PathVariable("id") String id,
            @RequestBody Map<String, Object> body,
            @AuthenticationPrincipal UserPrincipal principal);

    @GetMapping
    ResponseEntity<ApiResponse<List<Map<String, Object>>>> listConsultations(
            @RequestParam(name = "salonId", required = false) Long salonId,
            @RequestParam(name = "clientEmail", required = false) String clientEmail,
            @AuthenticationPrincipal UserPrincipal principal);

    @GetMapping("/chairs")
    ResponseEntity<ApiResponse<List<Map<String, Object>>>> getChairStations(
            @RequestParam(name = "salonId", required = false) Long salonId,
            @AuthenticationPrincipal UserPrincipal principal);

    @PutMapping("/chairs/{chairNumber}")
    ResponseEntity<ApiResponse<Map<String, Object>>> saveChairStation(
            @PathVariable("chairNumber") int chairNumber,
            @RequestParam(name = "salonId", required = false) Long salonId,
            @RequestBody Map<String, Object> stationJson,
            @AuthenticationPrincipal UserPrincipal principal);

    @GetMapping("/chairs/count")
    ResponseEntity<ApiResponse<Integer>> getChairCount(
            @RequestParam(name = "salonId", required = false) Long salonId,
            @AuthenticationPrincipal UserPrincipal principal);

    @PutMapping("/chairs/count")
    ResponseEntity<ApiResponse<Integer>> setChairCount(
            @RequestParam(name = "salonId", required = false) Long salonId,
            @RequestBody Map<String, Integer> body,
            @AuthenticationPrincipal UserPrincipal principal);
}
