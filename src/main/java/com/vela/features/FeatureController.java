package com.vela.features;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Feature switches. Anyone (including guests) can read them, for the whole platform or for one business;
 * admins change the platform's, and each business's manager or director changes their own.
 */
@RestController
@RequiredArgsConstructor
public class FeatureController {

    private final FeatureService features;

    @GetMapping("/api/v1/public/features")
    public ResponseEntity<ApiResponse<Map<String, Object>>> read(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(features.view(salonId), "Features"));
    }

    @PutMapping("/api/v1/features")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> update(@RequestBody FeatureService.Update u) {
        return ResponseEntity.ok(ApiResponse.ok(features.update(u), "Features saved"));
    }

    @GetMapping("/api/v1/salon-features/{salonId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> salon(@PathVariable("salonId") Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(features.salonView(salonId), "Business features"));
    }

    @PutMapping("/api/v1/salon-features/{salonId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateSalon(@PathVariable("salonId") Long salonId,
                                                                       @RequestBody FeatureService.Update u) {
        return ResponseEntity.ok(ApiResponse.ok(features.updateSalon(salonId, u), "Features saved"));
    }
}
