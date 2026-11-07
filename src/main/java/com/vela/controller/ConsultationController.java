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
