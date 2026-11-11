package com.vela.consultopts;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Choice lists for consultation steps 1-6. Everyone signed in reads them; admins change them. */
@RestController
@RequestMapping("/api/v1/consultation-options")
@RequiredArgsConstructor
public class ConsultationOptionController {

    private final ConsultationOptionService service;

    public record SaveRequest(List<Map<String, Object>> items) {
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> all() {
        return ResponseEntity.ok(ApiResponse.ok(service.all(), "Consultation choices"));
    }

    @PutMapping("/{key}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> save(@PathVariable("key") String key, @RequestBody SaveRequest r) {
        return ResponseEntity.ok(ApiResponse.ok(service.save(key, r.items()), "Choices saved"));
    }

    @DeleteMapping("/{key}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> reset(@PathVariable("key") String key) {
        return ResponseEntity.ok(ApiResponse.ok(service.reset(key), "Choices reset to default"));
    }
}
