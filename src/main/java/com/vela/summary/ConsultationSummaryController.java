package com.vela.summary;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** The client's summary of a signed consultation: print / PDF page, email, text link, and the public link page. */
@RestController
@RequiredArgsConstructor
public class ConsultationSummaryController {

    private final ConsultationSummaryService summaries;

    @GetMapping("/api/v1/consultations/{id}/summary")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> summary(@PathVariable("id") String id) {
        return ResponseEntity.ok(ApiResponse.ok(summaries.summary(id), "Consultation summary"));
    }

    @PostMapping("/api/v1/consultations/{id}/summary/link")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> link(@PathVariable("id") String id) {
        return ResponseEntity.ok(ApiResponse.ok(summaries.link(id), "Summary link"));
    }

    @PostMapping("/api/v1/consultations/{id}/summary/email")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> email(@PathVariable("id") String id,
                                                                  @RequestBody(required = false) ConsultationSummaryService.EmailInput in) {
        return ResponseEntity.ok(ApiResponse.ok(summaries.emailIt(id, in), "Summary emailed"));
    }

    @PostMapping("/api/v1/consultations/{id}/summary/text")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> text(@PathVariable("id") String id,
                                                                 @RequestBody(required = false) ConsultationSummaryService.TextInput in) {
        return ResponseEntity.ok(ApiResponse.ok(summaries.textIt(id, in), "Summary link texted"));
    }

    @GetMapping("/api/v1/consultations/{id}/summary/sent")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> sent(@PathVariable("id") String id) {
        return ResponseEntity.ok(ApiResponse.ok(summaries.history(id), "Summary links"));
    }

    @DeleteMapping("/api/v1/consultations/{id}/summary/links")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> revoke(@PathVariable("id") String id) {
        return ResponseEntity.ok(ApiResponse.ok(summaries.revoke(id), "Summary links turned off"));
    }

    /** The page behind a texted or emailed link: no sign-in, the token is the key. */
    @GetMapping("/api/v1/public/consultation-summary/{token}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> byToken(@PathVariable("token") String token) {
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store")
                .header("Referrer-Policy", "no-referrer")
                .body(ApiResponse.ok(summaries.byToken(token), "Consultation summary"));
    }
}
