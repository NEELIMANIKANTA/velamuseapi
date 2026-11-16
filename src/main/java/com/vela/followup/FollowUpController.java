package com.vela.followup;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Book the next visit (staff and client) and the client's check-in answers. */
@RestController
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class FollowUpController {

    private final NextVisitService nextVisit;
    private final FollowUpService followUps;

    public record RatingInput(Integer rating, String note) {
    }

    @GetMapping("/api/v1/consultations/{id}/next-visit")
    public ResponseEntity<ApiResponse<Map<String, Object>>> forConsultation(@PathVariable String id) {
        return ResponseEntity.ok(ApiResponse.ok(nextVisit.forConsultation(id), "Next visit"));
    }

    @GetMapping("/api/v1/me/next-visit")
    public ResponseEntity<ApiResponse<Map<String, Object>>> mine() {
        return ResponseEntity.ok(ApiResponse.ok(nextVisit.forMe(), "Next visit"));
    }

    @GetMapping("/api/v1/me/follow-ups")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> pending() {
        return ResponseEntity.ok(ApiResponse.ok(followUps.pending(), "Check-ins"));
    }

    @PostMapping("/api/v1/me/follow-ups/{id}/rating")
    public ResponseEntity<ApiResponse<Map<String, Object>>> rate(@PathVariable Long id, @RequestBody RatingInput in) {
        return ResponseEntity.ok(ApiResponse.ok(followUps.rate(id, in == null ? null : in.rating(), in == null ? null : in.note()),
                "Thanks for your answer"));
    }
}
