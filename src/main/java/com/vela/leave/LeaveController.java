package com.vela.leave;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Leave requests for stylists and students. Rules live in {@link LeaveService}. */
@RestController
@RequestMapping("/api/v1/leave")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class LeaveController {

    private final LeaveService leave;

    public record DecisionRequest(Boolean approve, String note) {}

    public record MentorRequest(Long mentorUserId) {}

    @PostMapping
    public ResponseEntity<ApiResponse<Map<String, Object>>> request(@RequestBody LeaveService.LeaveInput in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(leave.request(in), "Leave requested"));
    }

    @GetMapping("/mine")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> mine() {
        return ResponseEntity.ok(ApiResponse.ok(leave.mine(), "My leave"));
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<ApiResponse<Map<String, Object>>> cancel(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(leave.cancel(id), "Leave cancelled"));
    }

    @GetMapping("/to-review")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> toReview() {
        return ResponseEntity.ok(ApiResponse.ok(leave.toReview(), "Leave to review"));
    }

    @PostMapping("/{id}/decision")
    public ResponseEntity<ApiResponse<Map<String, Object>>> decide(@PathVariable("id") Long id, @RequestBody DecisionRequest r) {
        if (r.approve() == null) throw new IllegalArgumentException("Say approve: true or false");
        return ResponseEntity.ok(ApiResponse.ok(leave.decide(id, r.approve(), r.note()), r.approve() ? "Leave approved" : "Leave rejected"));
    }

    @GetMapping("/salon")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> salon(
            @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(leave.salonCalendar(from, to, salonId), "Who is off"));
    }

    @GetMapping("/mentors")
    public ResponseEntity<ApiResponse<Map<String, Object>>> mentors(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(leave.mentorBoard(salonId), "Student mentors"));
    }

    @PutMapping("/mentors/{studentId}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> assignMentor(@PathVariable("studentId") Long studentId,
                                                                         @RequestBody MentorRequest r) {
        return ResponseEntity.ok(ApiResponse.ok(leave.assignMentor(studentId, r.mentorUserId()), "Mentor saved"));
    }
}
