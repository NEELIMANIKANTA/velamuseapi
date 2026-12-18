package com.vela.placement;

import com.vela.model.response.ApiResponse;
import com.vela.school.ExportFiles;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Partner salons and student placements. */
@RestController
@RequestMapping("/api/v1/placements")
@RequiredArgsConstructor
public class PlacementController {

    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final PlacementService placements;
    private final ExportFiles files;

    public record AnswerInput(Long mentorUserId, String reason) {}
    public record ReasonInput(String reason) {}
    public record LinkInput(Long schoolId, Long salonId) {}

    @GetMapping("/summary")
    public ResponseEntity<ApiResponse<Map<String, Object>>> summary() {
        return ResponseEntity.ok(ApiResponse.ok(placements.summary(), "Placements"));
    }

    // ---------------------------------------------------------------- partners

    @GetMapping("/partners")
    public ResponseEntity<ApiResponse<Map<String, Object>>> partners(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(placements.partners(salonId), "Partners"));
    }

    @PostMapping("/partners")
    public ResponseEntity<ApiResponse<Map<String, Object>>> ask(@RequestBody PlacementService.AskInput in) {
        return ResponseEntity.ok(ApiResponse.ok(placements.ask(in), "Request sent"));
    }

    @PostMapping("/partners/{id}/accept")
    public ResponseEntity<ApiResponse<Map<String, Object>>> acceptPartner(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(placements.answer(id, true), "You're partners now"));
    }

    @PostMapping("/partners/{id}/decline")
    public ResponseEntity<ApiResponse<Map<String, Object>>> declinePartner(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(placements.answer(id, false), "Declined"));
    }

    @PostMapping("/partners/{id}/end")
    public ResponseEntity<ApiResponse<Map<String, Object>>> endPartner(@PathVariable("id") Long id) {
        Map<String, Object> m = placements.endLink(id);
        return ResponseEntity.ok(ApiResponse.ok(m, String.valueOf(m.getOrDefault("message", "Ended"))));
    }

    @PostMapping("/partners/link")
    public ResponseEntity<ApiResponse<Map<String, Object>>> link(@RequestBody LinkInput in) {
        return ResponseEntity.ok(ApiResponse.ok(placements.adminLink(in.schoolId(), in.salonId()), "Linked"));
    }

    // ---------------------------------------------------------------- placements

    @GetMapping("/school")
    public ResponseEntity<ApiResponse<Map<String, Object>>> school(@RequestParam(name = "schoolId", required = false) Long schoolId,
                                                                   @RequestParam(name = "status", required = false) String status,
                                                                   @RequestParam(name = "salonId", required = false) Long salonId,
                                                                   @RequestParam(name = "q", required = false) String q) {
        return ResponseEntity.ok(ApiResponse.ok(placements.schoolList(schoolId, new PlacementService.Filter(status, salonId, q)), "Placements"));
    }

    @GetMapping("/school/export")
    public ResponseEntity<byte[]> export(@RequestParam(name = "schoolId", required = false) Long schoolId,
                                         @RequestParam(name = "status", required = false) String status,
                                         @RequestParam(name = "salonId", required = false) Long salonId,
                                         @RequestParam(name = "q", required = false) String q) {
        byte[] body = placements.exportXlsx(schoolId, new PlacementService.Filter(status, salonId, q));
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"vela-placements-" + LocalDate.now() + ".xlsx\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.parseMediaType(XLSX))
                .body(body);
    }

    /** The phone app's version: the file is kept for ten minutes behind a link the browser opens. */
    @PostMapping("/school/export/link")
    public ResponseEntity<ApiResponse<Map<String, Object>>> exportLink(@RequestParam(name = "schoolId", required = false) Long schoolId,
                                                                       @RequestParam(name = "status", required = false) String status,
                                                                       @RequestParam(name = "salonId", required = false) Long salonId,
                                                                       @RequestParam(name = "q", required = false) String q) {
        byte[] body = placements.exportXlsx(schoolId, new PlacementService.Filter(status, salonId, q));
        String token = files.keep(body, "vela-placements-" + LocalDate.now() + ".xlsx", XLSX);
        return ResponseEntity.ok(ApiResponse.ok(Map.of("url", "/public/school-export/file/" + token,
                "expiresInMinutes", ExportFiles.VALID_SECONDS / 60), "Download link"));
    }

    @GetMapping("/salon")
    public ResponseEntity<ApiResponse<Map<String, Object>>> salon(@RequestParam(name = "salonId", required = false) Long salonId,
                                                                  @RequestParam(name = "status", required = false) String status,
                                                                  @RequestParam(name = "q", required = false) String q) {
        return ResponseEntity.ok(ApiResponse.ok(placements.salonList(salonId, new PlacementService.Filter(status, null, q)), "Students on placement"));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<Map<String, Object>>> place(@RequestBody PlacementService.PlaceInput in) {
        return ResponseEntity.ok(ApiResponse.ok(placements.place(in), "Placement sent to the salon"));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> detail(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(placements.detail(id), "Placement"));
    }

    @GetMapping("/{id}/mentors")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> mentors(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(placements.mentorChoices(id), "Mentors"));
    }

    @PostMapping("/{id}/accept")
    public ResponseEntity<ApiResponse<Map<String, Object>>> accept(@PathVariable("id") Long id, @RequestBody AnswerInput in) {
        return ResponseEntity.ok(ApiResponse.ok(placements.accept(id, in == null ? null : in.mentorUserId()), "Placement accepted"));
    }

    @PostMapping("/{id}/decline")
    public ResponseEntity<ApiResponse<Map<String, Object>>> decline(@PathVariable("id") Long id, @RequestBody(required = false) ReasonInput in) {
        return ResponseEntity.ok(ApiResponse.ok(placements.decline(id, in == null ? null : in.reason()), "Placement declined"));
    }

    @PostMapping("/{id}/mentor")
    public ResponseEntity<ApiResponse<Map<String, Object>>> mentor(@PathVariable("id") Long id, @RequestBody AnswerInput in) {
        return ResponseEntity.ok(ApiResponse.ok(placements.setMentor(id, in == null ? null : in.mentorUserId()), "Mentor changed"));
    }

    @PostMapping("/{id}/end")
    public ResponseEntity<ApiResponse<Map<String, Object>>> end(@PathVariable("id") Long id, @RequestBody(required = false) ReasonInput in) {
        return ResponseEntity.ok(ApiResponse.ok(placements.end(id, in == null ? null : in.reason()), "Placement ended"));
    }

    @PostMapping("/hours/{entryId}/confirm")
    public ResponseEntity<ApiResponse<Map<String, Object>>> confirmHours(@PathVariable("entryId") Long entryId) {
        return ResponseEntity.ok(ApiResponse.ok(placements.answerHours(entryId, true, null), "Hours confirmed"));
    }

    @PostMapping("/hours/{entryId}/reject")
    public ResponseEntity<ApiResponse<Map<String, Object>>> rejectHours(@PathVariable("entryId") Long entryId, @RequestBody(required = false) ReasonInput in) {
        return ResponseEntity.ok(ApiResponse.ok(placements.answerHours(entryId, false, in == null ? null : in.reason()), "Hours not confirmed"));
    }

    @PostMapping("/services/{logId}/confirm")
    public ResponseEntity<ApiResponse<Map<String, Object>>> confirmService(@PathVariable("logId") Long logId) {
        return ResponseEntity.ok(ApiResponse.ok(placements.confirmService(logId), "Service confirmed"));
    }
}
