package com.vela.academy;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Vela Academy API. Fine-grained rules live in {@link AcademyService}. */
@RestController
@RequestMapping("/api/v1/academy")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class AcademyController {

    private static final Pattern RANGE = Pattern.compile("bytes=(\\d*)-(\\d*)");

    private final AcademyService academy;
    private final ClassService classService;

    // ---- videos

    /** multipart: file (compressed on the phone, max 100 MB), kind LESSON|PRACTICE, durationSeconds */
    @PostMapping(value = "/videos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam("kind") VideoAsset.Kind kind,
            @RequestParam(name = "durationSeconds", required = false) Integer durationSeconds) throws IOException {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(academy.uploadVideo(file, kind, durationSeconds), "Video uploaded"));
    }

    /** Admin: write/read/delete a tiny file to prove video storage works on this server. */
    @GetMapping("/storage/health")
    public ResponseEntity<ApiResponse<Map<String, Object>>> storageHealth() {
        return ResponseEntity.ok(ApiResponse.ok(academy.storageSelfTest(), "Video storage check"));
    }

    /** Plays a video. Supports HTTP Range so players can seek without downloading it all. */
    /** A playback link for players that can't send the sign-in header (web browsers). */
    @GetMapping("/videos/{id}/link")
    public ResponseEntity<ApiResponse<Map<String, Object>>> link(@PathVariable("id") String id) {
        return ResponseEntity.ok(ApiResponse.ok(academy.playbackLink(id), "Playback link"));
    }

    /**
     * Works with the sign-in header, or with a signed link from {@code /videos/{id}/link}
     * (the path is open in SecurityConfig; access is checked here).
     */
    @GetMapping("/videos/{id}/stream")
    @PreAuthorize("permitAll()")
    public ResponseEntity<StreamingResponseBody> stream(@PathVariable("id") String id,
                                                        @RequestHeader(value = HttpHeaders.RANGE, required = false) String range,
                                                        @RequestParam(name = "exp", required = false) Long exp,
                                                        @RequestParam(name = "sig", required = false) String sig) throws IOException {
        VideoAsset v = sig != null ? academy.videoForSignedLink(id, exp, sig) : null;
        if (v == null) {
            if (sig != null && org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication() == null) {
                throw new org.springframework.security.access.AccessDeniedException("This video link has expired. Open the lesson again.");
            }
            v = academy.videoForPlayback(id);
        }
        long size = v.getSizeBytes();
        long start = 0;
        long end = size - 1;
        boolean partial = false;
        if (range != null) {
            Matcher m = RANGE.matcher(range.trim());
            if (m.matches()) {
                String a = m.group(1);
                String b = m.group(2);
                if (a.isEmpty() && !b.isEmpty()) {               // last N bytes
                    start = Math.max(0, size - Long.parseLong(b));
                } else {
                    start = a.isEmpty() ? 0 : Long.parseLong(a);
                    if (!b.isEmpty()) end = Math.min(Long.parseLong(b), size - 1);
                }
                if (start > end || start >= size) {
                    return ResponseEntity.status(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                            .header(HttpHeaders.CONTENT_RANGE, "bytes */" + size).build();
                }
                partial = true;
            }
        }
        final long from = start;
        final long to = end;
        InputStream in = academy.openRange(v, from, to);
        StreamingResponseBody body = out -> {
            try (in) {
                in.transferTo(out);
            }
        };
        ResponseEntity.BodyBuilder b = ResponseEntity.status(partial ? HttpStatus.PARTIAL_CONTENT : HttpStatus.OK)
                .contentType(MediaType.parseMediaType(v.getContentType()))
                .contentLength(to - from + 1)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600");
        if (partial) b.header(HttpHeaders.CONTENT_RANGE, "bytes " + from + "-" + to + "/" + size);
        b.header("X-Content-Type-Options", "nosniff");
        if (v.getFileName() != null) {
            // PDFs and pictures open in the browser; slides and documents download with their own name.
            String ct = v.getContentType();
            boolean inline = ct.startsWith("image/") || ct.equals("application/pdf");
            b.header(HttpHeaders.CONTENT_DISPOSITION, org.springframework.http.ContentDisposition
                    .builder(inline ? "inline" : "attachment").filename(v.getFileName(), java.nio.charset.StandardCharsets.UTF_8).build().toString());
        }
        return b.body(body);
    }

    // ---- lessons (educators)

    public record LessonRequest(String title, String description, String videoId, List<String> fileIds) {}

    public record AssignRequest(List<Long> studentIds,
                                List<Long> classIds,
                                @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueDate,
                                Boolean requirePractice) {}

    @PostMapping("/lessons")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createLesson(@RequestBody LessonRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(academy.createLesson(r.title(), r.description(), r.videoId(), r.fileIds()), "Lesson created"));
    }

    @GetMapping("/lessons")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> library() {
        return ResponseEntity.ok(ApiResponse.ok(academy.library(), "Video library"));
    }

    @DeleteMapping("/lessons/{id}")
    public ResponseEntity<ApiResponse<String>> deleteLesson(@PathVariable("id") Long id) {
        academy.deleteLesson(id);
        return ResponseEntity.ok(ApiResponse.ok("deleted", "Lesson deleted"));
    }

    @GetMapping("/students")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> students() {
        return ResponseEntity.ok(ApiResponse.ok(academy.students(), "Students"));
    }

    @PostMapping("/lessons/{id}/assign")
    public ResponseEntity<ApiResponse<Map<String, Object>>> assign(@PathVariable("id") Long id, @RequestBody AssignRequest r) {
        return ResponseEntity.ok(ApiResponse.ok(
                academy.assign(id, r.studentIds(), r.classIds(), r.dueDate(), Boolean.TRUE.equals(r.requirePractice())), "Lesson assigned"));
    }

    // ---- classes (groups of students)

    @GetMapping("/classes")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> classes(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(classService.list(salonId), "Classes"));
    }

    @PostMapping("/classes")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createClass(@RequestBody ClassService.ClassInput in) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(classService.create(in), "Class created"));
    }

    @PutMapping("/classes/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateClass(@PathVariable("id") Long id, @RequestBody ClassService.ClassInput in) {
        return ResponseEntity.ok(ApiResponse.ok(classService.update(id, in), "Class saved"));
    }

    @DeleteMapping("/classes/{id}")
    public ResponseEntity<ApiResponse<String>> deleteClass(@PathVariable("id") Long id) {
        classService.delete(id);
        return ResponseEntity.ok(ApiResponse.ok("deleted", "Class deleted"));
    }

    // ---- students

    public record ProgressRequest(Integer watchedSeconds, Boolean completed) {}

    public record PracticeRequest(Long assignmentId, String title, String videoId, List<String> photoIds, String activity) {}

    /** goals: activity name to practical goal (optional). */
    public record ActivitiesRequest(List<String> activities, Map<String, Integer> goals) {}

    @GetMapping("/activities")
    public ResponseEntity<ApiResponse<Map<String, Object>>> activities(@RequestParam(name = "salonId", required = false) Long salonId) {
        return ResponseEntity.ok(ApiResponse.ok(academy.activities(salonId), "Practice activities"));
    }

    @PutMapping("/activities")
    public ResponseEntity<ApiResponse<Map<String, Object>>> saveActivities(@RequestBody ActivitiesRequest r) {
        return ResponseEntity.ok(ApiResponse.ok(academy.saveActivities(r.activities(), r.goals()), "Practice activities saved"));
    }

    /** A lesson file (kind FILE: PDF, picture, slides, document) or a practice photo (kind PHOTO). */
    @PostMapping(value = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Map<String, Object>>> uploadFile(@RequestPart("file") MultipartFile file,
                                                                       @RequestParam("kind") String kind) throws IOException {
        VideoAsset.Kind k = "PHOTO".equalsIgnoreCase(kind) ? VideoAsset.Kind.PHOTO
                : "COURSE_FILE".equalsIgnoreCase(kind) ? VideoAsset.Kind.COURSE_FILE : VideoAsset.Kind.FILE;
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(academy.uploadFile(file, k), "File uploaded"));
    }

    @GetMapping("/my/assignments")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> myAssignments() {
        return ResponseEntity.ok(ApiResponse.ok(academy.myAssignments(), "My lessons"));
    }

    @PostMapping("/my/assignments/{id}/progress")
    public ResponseEntity<ApiResponse<Map<String, Object>>> progress(@PathVariable("id") Long id, @RequestBody ProgressRequest r) {
        return ResponseEntity.ok(ApiResponse.ok(academy.progress(id, r.watchedSeconds(), r.completed()), "Progress saved"));
    }

    @PostMapping("/my/practice")
    public ResponseEntity<ApiResponse<Map<String, Object>>> submitPractice(@RequestBody PracticeRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(academy.submitPractice(r.assignmentId(), r.title(), r.videoId(), r.photoIds(), r.activity()), "Practice sent"));
    }

    @GetMapping("/my/practice")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> myPractice() {
        return ResponseEntity.ok(ApiResponse.ok(academy.myPractice(), "My practice"));
    }

    // ---- grading

    public record GradeRequest(Integer grade, String feedback) {}

    @GetMapping("/practice/to-grade")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> toGrade() {
        return ResponseEntity.ok(ApiResponse.ok(academy.toGrade(), "Practice to grade"));
    }

    @PostMapping("/practice/{id}/grade")
    public ResponseEntity<ApiResponse<Map<String, Object>>> grade(@PathVariable("id") Long id, @RequestBody GradeRequest r) {
        if (r.grade() == null) throw new IllegalArgumentException("Grade must be 1 to 5");
        return ResponseEntity.ok(ApiResponse.ok(academy.grade(id, r.grade(), r.feedback()), "Practice graded"));
    }
}
