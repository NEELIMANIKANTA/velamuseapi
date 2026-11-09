package com.vela.account;

import com.vela.academy.VideoLinkSigner;
import com.vela.model.response.ApiResponse;
import com.vela.security.AccessRules;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/** The signed-in person's own account: texts, a copy of their data, deleting the account. */
@RestController
@RequiredArgsConstructor
public class AccountController {

    /** A download link for "my data" works for 15 minutes. */
    static final long EXPORT_LINK_SECONDS = 15 * 60;

    private final AccountService accounts;
    private final AccessRules access;
    private final VideoLinkSigner signer;
    private final JsonMapper json;

    public record DeleteRequest(String confirm) {}

    @GetMapping("/api/v1/me/messaging")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> messaging() {
        return ResponseEntity.ok(ApiResponse.ok(accounts.messaging(access.current().getUserId()), "Text messages"));
    }

    @PutMapping("/api/v1/me/messaging")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveMessaging(@RequestBody AccountService.MessagingInput in) {
        return ResponseEntity.ok(ApiResponse.ok(accounts.saveMessaging(access.current().getUserId(), in), "Saved"));
    }

    /** A short-lived link the app opens in the browser to download the person's data as a file. */
    @PostMapping("/api/v1/me/export-link")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> exportLink() {
        Long id = access.current().getUserId();
        long exp = Instant.now().getEpochSecond() + EXPORT_LINK_SECONDS;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("path", "/api/v1/public/my-data/" + id + "?exp=" + exp + "&sig=" + signer.sign(exportKey(id), exp));
        m.put("expiresAt", Instant.ofEpochSecond(exp).toString());
        return ResponseEntity.ok(ApiResponse.ok(m, "Download link"));
    }

    @GetMapping("/api/v1/me/export")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> export() {
        return ResponseEntity.ok(ApiResponse.ok(accounts.export(access.current().getUserId()), "Your data"));
    }

    /** The file itself, for a signed link (no sign-in header: it's opened in a browser). */
    @GetMapping("/api/v1/public/my-data/{userId}")
    public ResponseEntity<byte[]> download(@PathVariable("userId") Long userId,
                                           @RequestParam("exp") Long exp, @RequestParam("sig") String sig) {
        if (exp == null || exp < Instant.now().getEpochSecond() || !signer.valid(exportKey(userId), exp, sig)) {
            return ResponseEntity.status(403).contentType(MediaType.TEXT_PLAIN)
                    .body("This download link has expired. Open the app and tap Download my data again.".getBytes());
        }
        byte[] body = json.writerWithDefaultPrettyPrinter().writeValueAsBytes(accounts.export(userId));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"vela-muse-my-data-" + LocalDate.now() + ".json\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    @GetMapping("/api/v1/me/delete-preview")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Map<String, Object>>> deletePreview() {
        return ResponseEntity.ok(ApiResponse.ok(accounts.deletePreview(access.current().getUserId()), "Before you delete"));
    }

    @PostMapping("/api/v1/me/delete")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<String>> delete(@RequestBody DeleteRequest r, HttpServletRequest request) {
        accounts.delete(access.current().getUserId(), r == null ? null : r.confirm(), request.getRemoteAddr());
        return ResponseEntity.ok(ApiResponse.ok("deleted", "Your account was deleted"));
    }

    private static String exportKey(Long userId) {
        return "my-data:" + userId;
    }
}
