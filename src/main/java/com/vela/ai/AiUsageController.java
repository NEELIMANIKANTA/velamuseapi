package com.vela.ai;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** AI usage for the admin dashboard (admins: every studio or one; managers: their own studio). */
@RestController
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class AiUsageController {

    private final AiUsageService service;

    @GetMapping("/api/v1/ai/usage")
    public ResponseEntity<ApiResponse<Map<String, Object>>> usage(@RequestParam(defaultValue = "30") int days,
                                                                  @RequestParam(required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(service.report(days, salonId), "AI usage"));
    }

    @PutMapping("/api/v1/ai/usage/prices")
    public ResponseEntity<ApiResponse<Map<String, Object>>> prices(@RequestBody AiUsageService.Prices in) {
        return ResponseEntity.ok(ApiResponse.ok(service.savePrices(in), "Prices saved"));
    }
}
