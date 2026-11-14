package com.vela.mail;

import com.vela.model.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Forgot password (public) and the admin's email settings and templates. */
@RestController
@RequiredArgsConstructor
public class EmailController {

    private final EmailService email;
    private final PasswordResetService resets;

    private static <T> ResponseEntity<ApiResponse<T>> ok(T data, String msg) {
        return ResponseEntity.ok(ApiResponse.ok(data, msg));
    }

    static String ip(HttpServletRequest req) {
        String fwd = req.getHeader("X-Forwarded-For");
        String ip = fwd != null && !fwd.isBlank() ? fwd.split(",")[0].trim() : req.getRemoteAddr();
        return ip == null ? "" : ip.substring(0, Math.min(64, ip.length()));
    }

    // ---------------------------------------------------------------- forgot password (no sign-in)

    public record ForgotRequest(String email) {
    }

    public record ResetRequest(String token, String password) {
    }

    @PostMapping("/api/v1/public/auth/forgot-password")
    public ResponseEntity<ApiResponse<Map<String, Object>>> forgot(@RequestBody ForgotRequest r, HttpServletRequest req) {
        return ok(resets.request(r == null ? null : r.email(), ip(req)), "Password reset");
    }

    @GetMapping("/api/v1/public/auth/reset-password")
    public ResponseEntity<ApiResponse<Map<String, Object>>> check(@RequestParam("token") String token) {
        return ok(resets.check(token), "Reset link");
    }

    @PostMapping("/api/v1/public/auth/reset-password")
    public ResponseEntity<ApiResponse<Map<String, Object>>> reset(@RequestBody ResetRequest r, HttpServletRequest req) {
        return ok(resets.reset(r.token(), r.password(), ip(req)), "Password changed");
    }

    // ---------------------------------------------------------------- admin: email settings and templates

    @GetMapping("/api/v1/admin/email/settings")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> settings() {
        return ok(email.settingsView(), "Email settings");
    }

    @PutMapping("/api/v1/admin/email/settings")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateSettings(@RequestBody EmailService.SettingsInput in) {
        return ok(email.updateSettings(in), "Email settings saved");
    }

    public record TestRequest(String to) {
    }

    @PostMapping("/api/v1/admin/email/test")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> test(@RequestBody TestRequest r) {
        return ok(email.sendTest(r == null ? null : r.to()), "Test email");
    }

    @GetMapping("/api/v1/admin/email/studios")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> studios() {
        return ok(email.studios(), "Studio email");
    }

    @GetMapping("/api/v1/admin/email/studios/{salonId}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> studio(@PathVariable("salonId") Long salonId) {
        return ok(email.studioView(salonId), "Studio email");
    }

    @PutMapping("/api/v1/admin/email/studios/{salonId}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateStudio(@PathVariable("salonId") Long salonId,
                                                                        @RequestBody EmailService.SettingsInput in) {
        return ok(email.updateStudio(salonId, in), "Studio email saved");
    }

    @DeleteMapping("/api/v1/admin/email/studios/{salonId}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> removeStudio(@PathVariable("salonId") Long salonId) {
        return ok(email.removeStudio(salonId), "This studio now uses the default email");
    }

    @PostMapping("/api/v1/admin/email/studios/{salonId}/test")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> testStudio(@PathVariable("salonId") Long salonId, @RequestBody TestRequest r) {
        return ok(email.sendStudioTest(salonId, r == null ? null : r.to()), "Test email");
    }

    @GetMapping("/api/v1/admin/email/templates")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> templates() {
        return ok(email.templateList(), "Email templates");
    }

    @PutMapping("/api/v1/admin/email/templates/{code}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveTemplate(@PathVariable("code") String code,
                                                                        @RequestBody EmailService.TemplateInput in) {
        return ok(email.saveTemplate(code, in), "Template saved");
    }

    @PostMapping("/api/v1/admin/email/templates/{code}/reset")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> resetTemplate(@PathVariable("code") String code) {
        return ok(email.resetTemplate(code), "Template reset to the original");
    }

    @PostMapping("/api/v1/admin/email/templates/{code}/preview")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> preview(@PathVariable("code") String code,
                                                                   @RequestBody(required = false) EmailService.TemplateInput draft) {
        return ok(email.preview(code, draft), "Preview");
    }
}
