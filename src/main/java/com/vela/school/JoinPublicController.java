package com.vela.school;

import com.vela.model.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Map;

/** The public student sign-up page behind a school's registration link (no sign-in). */
@RestController
@RequestMapping("/api/v1/public/join")
@RequiredArgsConstructor
public class JoinPublicController {

    private final JoinService join;

    static String ip(HttpServletRequest req) {
        String fwd = req.getHeader("X-Forwarded-For");
        String ip = fwd != null && !fwd.isBlank() ? fwd.split(",")[0].trim() : req.getRemoteAddr();
        return ip == null ? "" : ip.substring(0, Math.min(64, ip.length()));
    }

    @GetMapping("/{token}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> page(@PathVariable("token") String token) {
        return ResponseEntity.ok(ApiResponse.ok(join.page(token), "Student sign-up"));
    }

    @PostMapping("/{token}/code")
    public ResponseEntity<ApiResponse<Map<String, Object>>> code(@PathVariable("token") String token,
                                                                @RequestBody JoinService.CodeInput in, HttpServletRequest req) {
        return ResponseEntity.ok(ApiResponse.ok(join.sendCode(token, in, ip(req)), "Code sent"));
    }

    @PostMapping("/{token}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> signUp(@PathVariable("token") String token,
                                                                  @RequestBody JoinService.SignUpInput in) {
        return ResponseEntity.ok(ApiResponse.ok(join.signUp(token, in), "Signed up"));
    }

    @GetMapping(value = "/{token}/qr.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> qr(@PathVariable("token") String token, @RequestParam(name = "size", defaultValue = "480") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(1))).contentType(MediaType.IMAGE_PNG)
                .body(join.qr(token, size));
    }
}
