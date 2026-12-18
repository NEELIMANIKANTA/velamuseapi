package com.vela.school;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Attendance and hours, the learning roadmap, gap suggestions and the Excel / CSV export. */
@RestController
@RequestMapping("/api/v1/school")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class SchoolController {

    private final SchoolService school;
    private final ExportLinkSigner signer;
    private final EnrolmentService enrolments;
    private final StudentProfileService profiles;
    private final ExportFiles files;

    // ---- the school's rules and roadmap

    @GetMapping("/settings")
    public ResponseEntity<ApiResponse<Map<String, Object>>> settings(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(school.getSettings(salonId), "School rules"));
    }

    @PutMapping("/settings")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveSettings(@RequestParam(name = "salonId", required = false) Long salonId,
                                                                         @RequestBody SchoolService.SettingsInput in) {
        return ResponseEntity.ok(ApiResponse.ok(school.saveSettings(salonId, in), "Saved"));
    }

    @PutMapping("/roadmap")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveRoadmap(@RequestParam(name = "salonId", required = false) Long salonId,
                                                                        @RequestBody SchoolService.RoadmapInput in) {
        return ResponseEntity.ok(ApiResponse.ok(school.saveRoadmap(salonId, in), "Roadmap saved"));
    }

    // ---- students

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<Map<String, Object>>> me() {
        return ResponseEntity.ok(ApiResponse.ok(school.me(), "My hours"));
    }

    @PostMapping("/me/clock-in")
    public ResponseEntity<ApiResponse<Map<String, Object>>> clockIn(@RequestParam(name = "placementId", required = false) Long placementId) {
        return ResponseEntity.ok(ApiResponse.ok(school.clockIn(placementId), "Clocked in"));
    }

    @PostMapping("/me/clock-out")
    public ResponseEntity<ApiResponse<Map<String, Object>>> clockOut() {
        Map<String, Object> m = school.clockOut();
        return ResponseEntity.ok(ApiResponse.ok(m, String.valueOf(m.getOrDefault("message", "Clocked out"))));
    }

    @PostMapping("/me/check-in")
    public ResponseEntity<ApiResponse<Map<String, Object>>> checkIn() {
        return ResponseEntity.ok(ApiResponse.ok(school.checkIn(), "Marked here"));
    }

    /** A student adds a missed day; staff (with studentId) add hours for a student. */
    @PostMapping("/attendance")
    public ResponseEntity<ApiResponse<Map<String, Object>>> add(@RequestBody SchoolService.EntryInput in) {
        return ResponseEntity.ok(ApiResponse.ok(school.addEntry(in), "Added"));
    }

    @DeleteMapping("/attendance/{id}")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable("id") Long id) {
        school.deleteEntry(id);
        return ResponseEntity.ok(ApiResponse.ok(null, "Removed"));
    }

    // ---- instructors

    @GetMapping("/overview")
    public ResponseEntity<ApiResponse<Map<String, Object>>> overview(@RequestParam(name = "salonId", required = false) Long salonId,
                                                                     @RequestParam(name = "classId", required = false) Long classId) {
        return ResponseEntity.ok(ApiResponse.ok(school.overview(salonId, classId), "Attendance and hours"));
    }

    // ---- students: current and past, and their place at the school

    @GetMapping("/students")
    public ResponseEntity<ApiResponse<Map<String, Object>>> students(@RequestParam(name = "salonId", required = false) Long salonId,
                                                                     @RequestParam(name = "status", required = false) String status,
                                                                     @RequestParam(name = "q", required = false) String q,
                                                                     @RequestParam(name = "mentor", required = false) String mentor,
                                                                     @RequestParam(name = "classId", required = false) Long classId,
                                                                     @RequestParam(name = "programme", required = false) String programme,
                                                                     @RequestParam(name = "startMonth", required = false) String startMonth) {
        return ResponseEntity.ok(ApiResponse.ok(enrolments.list(salonId, new EnrolmentService.Filter(status, q, mentor, classId, programme, startMonth)), "Students"));
    }

    static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    /** The Students list, as shown (tab, search and filters), as an Excel file. */
    @GetMapping("/students/export")
    public ResponseEntity<byte[]> exportStudents(@RequestParam(name = "salonId", required = false) Long salonId,
                                                 @RequestParam(name = "status", required = false) String status,
                                                 @RequestParam(name = "q", required = false) String q,
                                                 @RequestParam(name = "mentor", required = false) String mentor,
                                                 @RequestParam(name = "classId", required = false) Long classId,
                                                 @RequestParam(name = "programme", required = false) String programme,
                                                 @RequestParam(name = "startMonth", required = false) String startMonth) {
        byte[] body = enrolments.exportXlsx(salonId, new EnrolmentService.Filter(status, q, mentor, classId, programme, startMonth));
        return file(body, "vela-students-" + LocalDate.now() + ".xlsx", XLSX);
    }

    /** The phone app's version: the file is made now and kept for ten minutes behind a link the browser opens. */
    @PostMapping("/students/export/link")
    public ResponseEntity<ApiResponse<Map<String, Object>>> exportStudentsLink(@RequestParam(name = "salonId", required = false) Long salonId,
                                                                               @RequestParam(name = "status", required = false) String status,
                                                                               @RequestParam(name = "q", required = false) String q,
                                                                               @RequestParam(name = "mentor", required = false) String mentor,
                                                                               @RequestParam(name = "classId", required = false) Long classId,
                                                                               @RequestParam(name = "programme", required = false) String programme,
                                                                               @RequestParam(name = "startMonth", required = false) String startMonth) {
        byte[] body = enrolments.exportXlsx(salonId, new EnrolmentService.Filter(status, q, mentor, classId, programme, startMonth));
        String token = files.keep(body, "vela-students-" + LocalDate.now() + ".xlsx", XLSX);
        return ResponseEntity.ok(ApiResponse.ok(Map.of("url", "/public/school-export/file/" + token,
                "expiresInMinutes", ExportFiles.VALID_SECONDS / 60), "Download link"));
    }

    static ResponseEntity<byte[]> file(byte[] body, String name, String type) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(MediaType.parseMediaType(type))
                .body(body);
    }

    /** Everything about one student on one page. */
    @GetMapping("/students/{id}/profile")
    public ResponseEntity<ApiResponse<Map<String, Object>>> profile(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(profiles.profile(id), "Student"));
    }

    @GetMapping("/students/{id}/enrolment")
    public ResponseEntity<ApiResponse<Map<String, Object>>> enrolment(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(enrolments.detail(id), "Student status"));
    }

    @PostMapping("/students/{id}/status")
    public ResponseEntity<ApiResponse<Map<String, Object>>> status(@PathVariable("id") Long id, @RequestBody EnrolmentService.ChangeInput in) {
        Map<String, Object> d = enrolments.change(id, in);
        return ResponseEntity.ok(ApiResponse.ok(d, d.get("fullName") + " is now " + String.valueOf(d.get("label")).toLowerCase()));
    }

    @GetMapping("/students/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> student(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(school.studentDetail(id), "Student hours"));
    }

    @PutMapping("/students/{id}/progress")
    public ResponseEntity<ApiResponse<Map<String, Object>>> progress(@PathVariable("id") Long id, @RequestBody SchoolService.ProgressInput in) {
        return ResponseEntity.ok(ApiResponse.ok(school.saveProgress(id, in), "Saved"));
    }

    @GetMapping("/attendance/pending")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> pending(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(school.pending(salonId), "Waiting for you"));
    }

    @PostMapping("/attendance/{id}/confirm")
    public ResponseEntity<ApiResponse<Map<String, Object>>> confirm(@PathVariable("id") Long id) {
        return ResponseEntity.ok(ApiResponse.ok(school.confirm(id), "Confirmed"));
    }

    @PostMapping("/attendance/confirm")
    public ResponseEntity<ApiResponse<Map<String, Object>>> confirmMany(@RequestBody SchoolService.IdsInput in) {
        return ResponseEntity.ok(ApiResponse.ok(school.confirmMany(in), "Confirmed"));
    }

    @PostMapping("/attendance/{id}/reject")
    public ResponseEntity<ApiResponse<Map<String, Object>>> reject(@PathVariable("id") Long id, @RequestBody SchoolService.RejectInput in) {
        return ResponseEntity.ok(ApiResponse.ok(school.reject(id, in), "Not counted"));
    }

    @PutMapping("/attendance/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> correct(@PathVariable("id") Long id, @RequestBody SchoolService.EntryInput in) {
        return ResponseEntity.ok(ApiResponse.ok(school.correct(id, in), "Corrected"));
    }

    // ---- export

    /** The phone app's export: a ten-minute link the browser downloads (access is checked now). */
    @PostMapping("/export/{kind}/link")
    public ResponseEntity<ApiResponse<Map<String, Object>>> exportLink(@PathVariable("kind") String kind,
                                                                       @RequestParam(name = "salonId", required = false) Long salonId,
                                                                       @RequestParam(name = "classId", required = false) Long classId,
                                                                       @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                                       @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (!List.of("students", "attendance", "services").contains(kind)) throw new IllegalArgumentException("Export students, attendance or services");
        Long salon = school.exportSalon(salonId);
        school.exportCsv(salon, kind, classId, from, to); // checks the dates now, so a bad range fails here and not in the browser
        long exp = signer.expiry();
        String payload = payload(kind, salon, classId, from, to);
        String url = "/public/school-export/" + kind + "?s=" + salon + (classId != null ? "&c=" + classId : "")
                + (from != null ? "&from=" + from : "") + (to != null ? "&to=" + to : "") + "&exp=" + exp + "&sig=" + signer.sign(payload, exp);
        return ResponseEntity.ok(ApiResponse.ok(Map.of("url", url, "expiresInMinutes", ExportLinkSigner.VALID_SECONDS / 60), "Download link"));
    }

    static String payload(String kind, Long salon, Long classId, LocalDate from, LocalDate to) {
        return kind + "|" + salon + "|" + classId + "|" + from + "|" + to;
    }

    @GetMapping("/export/{kind}")
    public ResponseEntity<byte[]> export(@PathVariable("kind") String kind,
                                         @RequestParam(name = "salonId", required = false) Long salonId,
                                         @RequestParam(name = "classId", required = false) Long classId,
                                         @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return csv(kind, school.exportCsv(school.exportSalon(salonId), kind, classId, from, to));
    }

    static ResponseEntity<byte[]> csv(String kind, String body) {
        String name = "vela-" + kind + "-" + LocalDate.now() + ".csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(body.getBytes(StandardCharsets.UTF_8));
    }
}
