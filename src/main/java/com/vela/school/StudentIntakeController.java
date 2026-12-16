package com.vela.school;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** Adding students: one by one, from a CSV or Excel file, and the registration link with its sign-ups. */
@RestController
@RequestMapping("/api/v1/school")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class StudentIntakeController {

    private final StudentIntakeService intake;
    private final JoinService join;

    @GetMapping("/students/new")
    public ResponseEntity<ApiResponse<Map<String, Object>>> form(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(intake.formData(salonId), "Add a student"));
    }

    @PostMapping("/students/check")
    public ResponseEntity<ApiResponse<Map<String, Object>>> check(@RequestBody StudentIntakeService.StudentInput in) {
        return ResponseEntity.ok(ApiResponse.ok(intake.checkOne(in), "Checked"));
    }

    @PostMapping("/students")
    public ResponseEntity<ApiResponse<Map<String, Object>>> add(@RequestBody StudentIntakeService.StudentInput in) {
        return ResponseEntity.ok(ApiResponse.ok(intake.addOne(in), "Student added"));
    }

    @PostMapping("/students/{id}/welcome")
    public ResponseEntity<ApiResponse<Map<String, Object>>> welcome(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(intake.resendWelcome(id), "Welcome link"));
    }

    @PostMapping(value = "/students/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> importFile(@RequestPart("file") MultipartFile file,
                                                                      @RequestParam(name = "commit", defaultValue = "false") boolean commit,
                                                                      @RequestParam(name = "sendWelcome", defaultValue = "true") boolean sendWelcome,
                                                                      @RequestParam(name = "salonId", required = false) Long salonId) throws IOException {
        return ResponseEntity.ok(ApiResponse.ok(intake.importFile(file, commit, sendWelcome, salonId), commit ? "Students added" : "File checked"));
    }

    @GetMapping(value = "/students/import/template", produces = "text/csv")
    public ResponseEntity<byte[]> template() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"students-template.csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(intake.template().getBytes(StandardCharsets.UTF_8));
    }

    // ---- the registration link and its sign-ups

    @GetMapping("/join-link")
    public ResponseEntity<ApiResponse<Map<String, Object>>> link(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(join.link(salonId), "Registration link"));
    }

    @PostMapping("/join-link")
    public ResponseEntity<ApiResponse<Map<String, Object>>> newLink(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(join.newLink(salonId), "New registration link"));
    }

    @PutMapping("/join-link")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateLink(@RequestParam(name = "salonId", required = false) Long salonId,
                                                                      @RequestBody JoinService.LinkSettings in) {
        return ResponseEntity.ok(ApiResponse.ok(join.updateLink(salonId, in), "Saved"));
    }

    @GetMapping("/join-requests")
    public ResponseEntity<ApiResponse<Map<String, Object>>> requests(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(join.requests(salonId), "Sign-ups"));
    }

    @PostMapping("/join-requests/{id}/approve")
    public ResponseEntity<ApiResponse<Map<String, Object>>> approve(@PathVariable("id") Long id,
                                                                   @RequestBody(required = false) JoinService.ApproveInput in) {
        return ResponseEntity.ok(ApiResponse.ok(join.approve(id, in), "Approved"));
    }

    @PostMapping("/join-requests/{id}/decline")
    public ResponseEntity<ApiResponse<Map<String, Object>>> decline(@PathVariable("id") Long id,
                                                                   @RequestBody(required = false) JoinService.DeclineInput in) {
        return ResponseEntity.ok(ApiResponse.ok(join.decline(id, in), "Declined"));
    }
}
