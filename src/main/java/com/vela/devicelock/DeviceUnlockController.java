package com.vela.devicelock;

import com.vela.model.response.ApiResponse;
import com.vela.model.response.AuthResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** App lock: turn it on or off for this phone (signed in), and sign in again after the phone is unlocked (public). */
@RestController
@RequiredArgsConstructor
public class DeviceUnlockController {

    private final DeviceUnlockService service;

    public record DeviceInput(String deviceUniqueId) {
    }

    public record UnlockInput(String deviceKey, String deviceUniqueId) {
    }

    @PostMapping("/api/v1/me/app-lock")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> enable(@RequestBody DeviceInput in, HttpServletRequest req) {
        return ResponseEntity.ok(ApiResponse.ok(service.enable(in == null ? null : in.deviceUniqueId(), ip(req)), "App lock is on"));
    }

    @PostMapping("/api/v1/me/app-lock/off")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> disable(@RequestBody DeviceInput in, HttpServletRequest req) {
        return ResponseEntity.ok(ApiResponse.ok(service.disable(in == null ? null : in.deviceUniqueId(), ip(req)), "App lock is off"));
    }

    @PostMapping("/api/v1/public/auth/app-lock-sign-in")
    public ResponseEntity<ApiResponse<AuthResponse>> unlock(@RequestBody UnlockInput in, HttpServletRequest req) {
        try {
            return ResponseEntity.ok(ApiResponse.ok(service.unlock(in == null ? null : in.deviceKey(), in == null ? null : in.deviceUniqueId(), ip(req)), "Signed in"));
        } catch (DeviceUnlockService.UnlockRefused e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.error(e.getMessage()));
        }
    }

    static String ip(HttpServletRequest req) {
        String fwd = req.getHeader("X-Forwarded-For");
        return fwd != null && !fwd.isBlank() ? fwd.split(",")[0].trim() : req.getRemoteAddr();
    }
}
