package com.vela.features;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** Feature switches: anyone (including guests) can read them; admins change them. */
@RestController
@RequiredArgsConstructor
public class FeatureController {

    private final FeatureService features;

    @GetMapping("/api/v1/public/features")
    public ResponseEntity<ApiResponse<Map<String, Object>>> read() {
        return ResponseEntity.ok(ApiResponse.ok(features.view(), "Features"));
    }

    @PutMapping("/api/v1/features")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> update(@RequestBody FeatureService.Update u) {
        return ResponseEntity.ok(ApiResponse.ok(features.update(u), "Features saved"));
    }
}
