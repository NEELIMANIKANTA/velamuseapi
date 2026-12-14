package com.vela.academy;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Student tracking (assignments, practical services, skill grades) and the School Director dashboard. */
@RestController
@RequestMapping("/api/v1/academy")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class TrackingController {

    private final TrackingService tracking;

    @GetMapping("/tracker")
    public ResponseEntity<ApiResponse<Map<String, Object>>> tracker(@RequestParam(name = "salonId", required = false) Long salonId,
                                                                    @RequestParam(name = "classId", required = false) Long classId) {
        return ResponseEntity.ok(ApiResponse.ok(tracking.tracker(salonId, classId), "Student tracker"));
    }

    @GetMapping("/tracker/students/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> student(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(tracking.studentDetail(id), "Student progress"));
    }

    @GetMapping("/services/students/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> services(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(tracking.servicesOf(id), "Practical services"));
    }

    @GetMapping("/services/me")
    public ResponseEntity<ApiResponse<Map<String, Object>>> myServices() {
        return ResponseEntity.ok(ApiResponse.ok(tracking.myServices(), "My practical services"));
    }

    @GetMapping("/services/pending")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> pending(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(tracking.pending(salonId), "Services to confirm"));
    }

    @PostMapping("/services/log")
    public ResponseEntity<ApiResponse<Map<String, Object>>> addLog(@RequestBody TrackingService.LogInput in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(tracking.addLog(in), "Service added"));
    }

    @PutMapping("/services/log/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateLog(@PathVariable("id") Long id,
                                                                      @RequestBody TrackingService.LogInput in) {
        return ResponseEntity.ok(ApiResponse.ok(tracking.updateLog(id, in), "Service updated"));
    }

    @DeleteMapping("/services/log/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteLog(@PathVariable("id") Long id) {
        tracking.deleteLog(id);
        return ResponseEntity.ok(ApiResponse.ok(null, "Service removed"));
    }

    @PostMapping("/services/log/{id}/confirm")
    public ResponseEntity<ApiResponse<Map<String, Object>>> confirm(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(tracking.confirmLog(id), "Service confirmed"));
    }

    @PutMapping("/services/skill")
    public ResponseEntity<ApiResponse<Map<String, Object>>> skill(@RequestBody TrackingService.SkillInput in) {
        return ResponseEntity.ok(ApiResponse.ok(tracking.setSkill(in), "Skill grade saved"));
    }

    @GetMapping("/school-dashboard")
    public ResponseEntity<ApiResponse<Map<String, Object>>> dashboard(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(tracking.schoolDashboard(salonId), "School dashboard"));
    }
}
