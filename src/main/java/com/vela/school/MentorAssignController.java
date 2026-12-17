package com.vela.school;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** Assigning students to instructors and classes, one or many at a time. */
@RestController
@RequestMapping("/api/v1/school")
@RequiredArgsConstructor
public class MentorAssignController {

    private final MentorAssignService assign;

    @GetMapping("/students/assign")
    public ResponseEntity<ApiResponse<Map<String, Object>>> options(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(assign.options(salonId), "Instructors and classes"));
    }

    @PostMapping("/students/assign")
    public ResponseEntity<ApiResponse<Map<String, Object>>> assign(@RequestBody MentorAssignService.AssignInput in) {
        Map<String, Object> r = assign.assign(in);
        return ResponseEntity.ok(ApiResponse.ok(r, r.get("message").toString()));
    }

    @PostMapping("/students/move")
    public ResponseEntity<ApiResponse<Map<String, Object>>> move(@RequestBody MentorAssignService.MoveInput in) {
        Map<String, Object> r = assign.move(in);
        return ResponseEntity.ok(ApiResponse.ok(r, r.get("message").toString()));
    }
}
