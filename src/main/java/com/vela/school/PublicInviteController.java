package com.vela.school;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** The page behind the invite email: see the invite, accept or decline it without signing in. */
@RestController
@RequestMapping("/api/v1/public/school-invite")
@RequiredArgsConstructor
public class PublicInviteController {

    private final MembershipService memberships;

    @GetMapping("/{token}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> show(@PathVariable("token") String token) {
        return ResponseEntity.ok(ApiResponse.ok(memberships.byToken(token), "Invite"));
    }

    @PostMapping("/{token}/accept")
    public ResponseEntity<ApiResponse<Map<String, Object>>> accept(@PathVariable("token") String token) {
        return ResponseEntity.ok(ApiResponse.ok(memberships.acceptByToken(token), "Invite accepted"));
    }

    @PostMapping("/{token}/decline")
    public ResponseEntity<ApiResponse<String>> decline(@PathVariable("token") String token) {
        memberships.declineByToken(token);
        return ResponseEntity.ok(ApiResponse.ok("Declined", "Invite declined"));
    }
}
