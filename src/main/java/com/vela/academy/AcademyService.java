package com.vela.academy;

import com.vela.controller.StylistLicenseController;
import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Vela Academy: lesson videos assigned per student, practice videos and grades.
 * <ul>
 *   <li>Educators (stylist, manager, admin) upload lessons and assign them to students of their salon.</li>
 *   <li>Students watch assigned lessons and upload practice videos.</li>
 *   <li>A licensed stylist or the manager of the salon grades practice (never their own).</li>
 * </ul>
 * Videos are compressed on the phone; the server accepts at most {@link #MAX_VIDEO_BYTES}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AcademyService {

    public static final long MAX_VIDEO_BYTES = 100L * 1024 * 1024;
    private static final Set<String> VIDEO_TYPES = Set.of(
            "video/mp4", "video/quicktime", "video/x-m4v", "video/3gpp", "video/webm");
    public static final long MAX_FILE_BYTES = 25L * 1024 * 1024;
    public static final long MAX_PHOTO_BYTES = 15L * 1024 * 1024;
    static final int MAX_LESSON_FILES = 10;
    static final int MAX_PRACTICE_PHOTOS = 6;
    private static final Set<String> PHOTO_TYPES = Set.of("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif");
    /** Lesson files: PDFs, pictures, slides, documents and spreadsheets. */
    private static final Map<String, String> FILE_TYPES = Map.ofEntries(
            Map.entry("application/pdf", "pdf"),
            Map.entry("image/jpeg", "jpg"), Map.entry("image/png", "png"), Map.entry("image/webp", "webp"),
            Map.entry("image/heic", "heic"), Map.entry("image/heif", "heif"),
            Map.entry("application/vnd.ms-powerpoint", "ppt"),
            Map.entry("application/vnd.openxmlformats-officedocument.presentationml.presentation", "pptx"),
            Map.entry("application/msword", "doc"),
            Map.entry("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx"),
            Map.entry("application/vnd.ms-excel", "xls"),
            Map.entry("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx"),
            Map.entry("text/plain", "txt"));
    private static final Map<String, String> EXT_TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"), Map.entry("jpg", "image/jpeg"), Map.entry("jpeg", "image/jpeg"),
            Map.entry("png", "image/png"), Map.entry("webp", "image/webp"), Map.entry("heic", "image/heic"),
            Map.entry("ppt", "application/vnd.ms-powerpoint"),
            Map.entry("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xls", "application/vnd.ms-excel"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry("txt", "text/plain"));

    /** The file's type, from what the browser said or, when that is vague, from its name. */
    private static String typeOf(MultipartFile file) {
        String type = Optional.ofNullable(file.getContentType()).orElse("").toLowerCase(Locale.ROOT);
        if (type.equals("image/jpg")) type = "image/jpeg";
        if (type.isBlank() || type.equals("application/octet-stream")) {
            String name = Optional.ofNullable(file.getOriginalFilename()).orElse("").toLowerCase(Locale.ROOT);
            int dot = name.lastIndexOf('.');
            if (dot >= 0) type = EXT_TYPES.getOrDefault(name.substring(dot + 1), type);
        }
        return type;
    }

    private static String cleanFileName(String name, String fallback) {
        if (name == null || name.isBlank()) return fallback;
        String n = name.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "").trim();
        return n.isEmpty() ? fallback : n.length() > 200 ? n.substring(n.length() - 200) : n;
    }

    /** A lesson file (PDF, picture, slides, document) or a practice photo. */
    @Transactional
    public Map<String, Object> uploadFile(MultipartFile file, VideoAsset.Kind kind) throws IOException {
        UserPrincipal p = access.current();
        if (kind == VideoAsset.Kind.FILE && !AccessRules.can(p, com.vela.roles.Permission.LESSONS_MANAGE)) {
            throw new AccessDeniedException("Your role doesn't allow adding lesson files");
        }
        if (kind == VideoAsset.Kind.PHOTO && !isStudent(p) && !isEducator(p)) {
            throw new AccessDeniedException("Only students can upload practice photos");
        }
        if (kind == VideoAsset.Kind.COURSE_FILE && !courseAccess.isPublisher(p)) {
            throw new AccessDeniedException("Only approved educators and the Admin can add course files");
        }
        if (kind != VideoAsset.Kind.FILE && kind != VideoAsset.Kind.PHOTO && kind != VideoAsset.Kind.COURSE_FILE) {
            throw new IllegalArgumentException("Upload videos with the video upload");
        }
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("No file was sent");
        String type = typeOf(file);
        String ext;
        if (kind == VideoAsset.Kind.PHOTO) {
            if (file.getSize() > MAX_PHOTO_BYTES) throw new IllegalArgumentException("Photo is larger than 15 MB");
            if (!PHOTO_TYPES.contains(type)) throw new IllegalArgumentException("Please upload a JPG, PNG, WebP or HEIC photo");
            ext = type.substring(type.indexOf('/') + 1).replace("jpeg", "jpg");
        } else {
            if (file.getSize() > MAX_FILE_BYTES) throw new IllegalArgumentException("File is larger than 25 MB");
            ext = FILE_TYPES.get(type);
            if (ext == null) throw new IllegalArgumentException("Please upload a PDF, picture, PowerPoint, Word, Excel or text file");
        }
        String id = UUID.randomUUID().toString();
        String folder = kind == VideoAsset.Kind.FILE ? "lesson-files" : kind == VideoAsset.Kind.COURSE_FILE ? "course-files" : "practice-photos";
        String salonPart = p.getSalonId() != null ? p.getSalonId().toString() : "platform";
        String key = folder + "/" + salonPart + "/" + id + "." + ext;
        try (InputStream in = file.getInputStream()) {
            store.put(key, in, file.getSize(), type);
        }
        VideoAsset v = videos.save(VideoAsset.builder()
                .id(id).kind(kind).salonId(p.getSalonId()).ownerUserId(p.getUserId())
                .contentType(type).sizeBytes(file.getSize())
                .fileName(cleanFileName(file.getOriginalFilename(), kind == VideoAsset.Kind.PHOTO ? "photo." + ext : "file." + ext))
                .storageKey(key).build());
        return videoJson(v);
    }

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.vela.billing.BillingService billing;

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.vela.market.CourseAccess courseAccess;

    private final VideoStore store;
    private final com.vela.school.StudentScope scope;
    private final VideoAssetRepository videos;
    private final LessonRepository lessons;
    private final LessonAssignmentRepository assignments;
    private final PracticeSubmissionRepository practice;
    private final UserRepository users;
    private final AccessRules access;
    private final VideoLinkSigner linkSigner;
    private final com.vela.notify.Notifier notifier;
    private final com.vela.roles.PermissionResolver permissions;
    private final ClassService classService;
    private final PracticeActivityRepository activityRepo;
    private final ServiceCounter serviceCounter;

    // ------------------------------------------------------------------ who is who

    private static boolean isEducator(UserPrincipal p) {
        return AccessRules.isAdmin(p) || AccessRules.has(p, Role.ROLE_MANAGER) || AccessRules.has(p, Role.ROLE_STYLIST);
    }

    private static boolean isStudent(UserPrincipal p) {
        return AccessRules.has(p, Role.ROLE_STUDENT);
    }

    private UserPrincipal educator() {
        UserPrincipal p = access.current();
        if (!isEducator(p)) throw new AccessDeniedException("Only stylists, managers and admins can do this");
        return p;
    }

    /** Creating, deleting and assigning lessons. */
    private UserPrincipal lessonManager() {
        UserPrincipal p = access.current();
        if (!AccessRules.can(p, com.vela.roles.Permission.LESSONS_MANAGE)) {
            throw new AccessDeniedException("Your role doesn't allow creating or assigning lessons");
        }
        return p;
    }

    private UserPrincipal grader() {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p)) return p;
        if (!AccessRules.can(p, com.vela.roles.Permission.PRACTICE_GRADE)) {
            throw new AccessDeniedException("Your role doesn't allow grading practice work");
        }
        if (AccessRules.has(p, Role.ROLE_MANAGER)) return p;
        if (AccessRules.has(p, Role.ROLE_STYLIST)) {
            if (StylistLicenseController.isLicensedProfessional(users.findById(p.getUserId()).orElse(null))) return p;
            throw StylistLicenseController.notLicensed();
        }
        throw new AccessDeniedException("Only a licensed stylist or the salon manager can grade practice");
    }

    private static boolean sameSalon(UserPrincipal p, Long salonId) {
        return AccessRules.isAdmin(p) || Objects.equals(p.getSalonId(), salonId);
    }

    // ------------------------------------------------------------------ videos

    @Transactional
    public Map<String, Object> uploadVideo(MultipartFile file, VideoAsset.Kind kind, Integer durationSeconds) throws IOException {
        UserPrincipal p = access.current();
        if (kind == VideoAsset.Kind.LESSON && !AccessRules.can(p, com.vela.roles.Permission.LESSONS_MANAGE)) {
            throw new AccessDeniedException("Your role doesn't allow uploading lessons");
        }
        if (kind == VideoAsset.Kind.PRACTICE && !isStudent(p) && !isEducator(p)) {
            throw new AccessDeniedException("Only students can upload practice videos");
        }
        if (kind == VideoAsset.Kind.COURSE_VIDEO && !courseAccess.isPublisher(p)) {
            throw new AccessDeniedException("Only approved educators and the Admin can upload course videos");
        }
        if (kind != VideoAsset.Kind.LESSON && kind != VideoAsset.Kind.PRACTICE && kind != VideoAsset.Kind.COURSE_VIDEO) {
            throw new IllegalArgumentException("Upload files with the file upload");
        }
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("No video was sent");
        if (file.getSize() > MAX_VIDEO_BYTES) {
            throw new IllegalArgumentException("Video is larger than 100 MB. Please compress it and try again.");
        }
        String type = Optional.ofNullable(file.getContentType()).orElse("").toLowerCase(Locale.ROOT);
        if (!VIDEO_TYPES.contains(type)) throw new IllegalArgumentException("Please upload an MP4 or MOV video");

        String id = UUID.randomUUID().toString();
        String folder = kind == VideoAsset.Kind.LESSON ? "lessons" : kind == VideoAsset.Kind.COURSE_VIDEO ? "course-videos" : "practice";
        String salonPart = p.getSalonId() != null ? p.getSalonId().toString() : "platform";
        String key = folder + "/" + salonPart + "/" + id + (type.equals("video/quicktime") ? ".mov" : ".mp4");
        try (InputStream in = file.getInputStream()) {
            store.put(key, in, file.getSize(), type);
        }
        VideoAsset v = videos.save(VideoAsset.builder()
                .id(id).kind(kind).salonId(p.getSalonId()).ownerUserId(p.getUserId())
                .contentType(type).sizeBytes(file.getSize())
                .durationSeconds(durationSeconds != null && durationSeconds > 0 && durationSeconds < 6 * 3600 ? durationSeconds : null)
                .storageKey(key).build());
        log.info("Video {} ({} bytes, {}) stored in {}", id, file.getSize(), kind, store.describe());
        return videoJson(v);
    }

    /** Throws unless the caller may watch this video. */
    @Transactional(readOnly = true)
    public VideoAsset videoForPlayback(String videoId) {
        UserPrincipal p = access.current();
        VideoAsset v = videos.findById(videoId).orElseThrow(() -> new IllegalArgumentException("Video not found"));
        if (AccessRules.isAdmin(p) || Objects.equals(v.getOwnerUserId(), p.getUserId())) return v;
        if (v.getKind() == VideoAsset.Kind.COURSE_VIDEO || v.getKind() == VideoAsset.Kind.COURSE_FILE) {
            // Marketplace media: open only when the course step (or cover) is open to this person.
            if (courseAccess.canOpenMedia(p, videoId)) return v;
            throw new AccessDeniedException("Get this course to open it");
        }
        if (isEducator(p) && (v.getSalonId() == null || Objects.equals(v.getSalonId(), p.getSalonId()))) return v;
        if (v.getKind() == VideoAsset.Kind.LESSON && isStudent(p)) {
            boolean assigned = lessons.findByVideoId(videoId).stream()
                    .anyMatch(l -> assignments.existsByLessonIdAndStudentUserId(l.getId(), p.getUserId()));
            if (assigned) return v;
        }
        if (v.getKind() == VideoAsset.Kind.FILE && isStudent(p)) {
            boolean assigned = lessons.findByFileIdsContaining(videoId).stream()
                    .filter(l -> l.fileIdList().contains(videoId))
                    .anyMatch(l -> assignments.existsByLessonIdAndStudentUserId(l.getId(), p.getUserId()));
            if (assigned) return v;
        }
        throw new AccessDeniedException("You can't watch this video");
    }

    /** After the normal access check: a playback link valid for a few hours (no header needed). */
    @Transactional(readOnly = true)
    public Map<String, Object> playbackLink(String videoId) {
        VideoAsset v = videoForPlayback(videoId);
        long exp = linkSigner.expiry();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("url", "/academy/videos/" + v.getId() + "/stream?exp=" + exp + "&sig=" + linkSigner.sign(v.getId(), exp));
        m.put("expiresAt", java.time.Instant.ofEpochSecond(exp).toString());
        return m;
    }

    /** Video for a signed link; null if the link is missing, wrong or expired. */
    @Transactional(readOnly = true)
    public VideoAsset videoForSignedLink(String videoId, Long exp, String sig) {
        if (!linkSigner.valid(videoId, exp, sig)) return null;
        return videos.findById(videoId).orElse(null);
    }

    public InputStream openRange(VideoAsset v, long start, long endInclusive) throws IOException {
        return store.open(v.getStorageKey(), start, endInclusive);
    }

    // ------------------------------------------------------------------ lessons

    @Transactional
    public Map<String, Object> createLesson(String title, String description, String videoId) {
        return createLesson(title, description, videoId, null);
    }

    /** A lesson is a video, files (PDFs, pictures, slides, documents), or both. */
    @Transactional
    public Map<String, Object> createLesson(String title, String description, String videoId, List<String> fileIds) {
        UserPrincipal p = lessonManager();
        boolean hasVideo = videoId != null && !videoId.isBlank();
        List<String> files = fileIds == null ? List.of() : fileIds.stream().filter(x -> x != null && !x.isBlank()).distinct().toList();
        if (!hasVideo && files.isEmpty()) throw new IllegalArgumentException("Add a lesson video or at least one file first");
        if (title == null || title.isBlank()) throw new IllegalArgumentException("Give the lesson a title");
        if (files.size() > MAX_LESSON_FILES) throw new IllegalArgumentException("A lesson can have at most " + MAX_LESSON_FILES + " files");
        if (hasVideo) {
            VideoAsset v = videos.findById(videoId).orElseThrow(() -> new IllegalArgumentException("Upload the video first"));
            if (v.getKind() != VideoAsset.Kind.LESSON || !Objects.equals(v.getOwnerUserId(), p.getUserId())) {
                throw new AccessDeniedException("Use a lesson video you uploaded");
            }
        }
        for (String f : files) {
            VideoAsset a = videos.findById(f).orElseThrow(() -> new IllegalArgumentException("Upload the file first"));
            if (a.getKind() != VideoAsset.Kind.FILE || !Objects.equals(a.getOwnerUserId(), p.getUserId())) {
                throw new AccessDeniedException("Use lesson files you uploaded");
            }
        }
        String desc = description != null ? description.trim() : null;
        if (desc != null && desc.length() > 1000) desc = desc.substring(0, 1000);
        Lesson l = lessons.save(Lesson.builder()
                .salonId(p.getSalonId()).title(title.trim().length() > 150 ? title.trim().substring(0, 150) : title.trim())
                .description(desc)
                .videoId(hasVideo ? videoId : null).fileIds(files.isEmpty() ? null : String.join(",", files))
                .createdByUserId(p.getUserId()).createdByName(p.getFullName()).build());
        return lessonJson(l);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> library() {
        UserPrincipal p = educator();
        List<Lesson> list = AccessRules.isAdmin(p) && p.getSalonId() == null
                ? lessons.findAllByOrderByCreatedAtDesc()
                : lessons.findBySalonIdOrSalonIdIsNullOrderByCreatedAtDesc(p.getSalonId());
        return list.stream().map(this::lessonJson).toList();
    }

    @Transactional
    public void deleteLesson(Long lessonId) {
        UserPrincipal p = lessonManager();
        Lesson l = lessons.findById(lessonId).orElseThrow(() -> new IllegalArgumentException("Lesson not found"));
        boolean mayDelete = AccessRules.isAdmin(p) || Objects.equals(l.getCreatedByUserId(), p.getUserId())
                || (AccessRules.has(p, Role.ROLE_MANAGER) && Objects.equals(l.getSalonId(), p.getSalonId()));
        if (!mayDelete) throw new AccessDeniedException("Only the person who uploaded it or the manager can delete a lesson");
        assignments.deleteAll(assignments.findByLessonId(lessonId));
        lessons.delete(l);
        List<String> media = new ArrayList<>(l.fileIdList());
        if (l.getVideoId() != null) media.add(l.getVideoId());
        for (String id : media) {
            videos.findById(id).ifPresent(v -> {
                store.delete(v.getStorageKey());
                videos.delete(v);
            });
        }
    }

    /** Students of the educator's salon, for the assign picker. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> students() {
        UserPrincipal p = educator();
        List<User> list = p.getSalonId() != null
                ? users.findBySalonIdAndRole(p.getSalonId(), Role.ROLE_STUDENT)
                : users.findByRole(Role.ROLE_STUDENT);
        return scope.filter(p, p.getSalonId(), list, User::getUserId).stream().filter(User::isActive)
                .map(u -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("userId", u.getUserId());
                    m.put("fullName", u.getFullName());
                    m.put("email", u.getEmail());
                    return m;
                }).toList();
    }

    @Transactional
    public Map<String, Object> assign(Long lessonId, List<Long> studentIds, LocalDate dueDate, boolean requirePractice) {
        return assign(lessonId, studentIds, null, dueDate, requirePractice);
    }

    /** Assign to students and/or whole classes (each student once). */
    @Transactional
    public Map<String, Object> assign(Long lessonId, List<Long> studentIds, List<Long> classIds, LocalDate dueDate, boolean requirePractice) {
        UserPrincipal me = access.current();
        // Instructors limited to their own students: a student picked by name must be theirs; from a class, only theirs get it.
        if (studentIds != null) {
            for (Long sid : studentIds) {
                if (me.getSalonId() != null) scope.check(me, me.getSalonId(), sid);
            }
        }
        if (classIds != null && !classIds.isEmpty()) {
            Set<Long> all = new LinkedHashSet<>(studentIds == null ? List.of() : studentIds);
            all.addAll(scope.filter(me, me.getSalonId(), classService.studentsOf(classIds, me), x -> x));
            if (all.isEmpty()) throw new IllegalArgumentException("That class has no students of yours yet");
            studentIds = new ArrayList<>(all);
        }
        UserPrincipal p = lessonManager();
        Lesson l = lessons.findById(lessonId).orElseThrow(() -> new IllegalArgumentException("Lesson not found"));
        if (l.getSalonId() != null && !sameSalon(p, l.getSalonId())) {
            throw new AccessDeniedException("This lesson belongs to another salon");
        }
        if (studentIds == null || studentIds.isEmpty()) throw new IllegalArgumentException("Pick at least one student");
        int added = 0;
        List<Long> told = new ArrayList<>();
        for (Long sid : new LinkedHashSet<>(studentIds)) {
            User s = users.findById(sid).orElseThrow(() -> new IllegalArgumentException("Student not found: " + sid));
            if (!s.hasRole(Role.ROLE_STUDENT)) throw new IllegalArgumentException(s.getFullName() + " is not a student");
            Long studentSalon = s.getSalon() != null ? s.getSalon().getSalonId() : null;
            if (!sameSalon(p, studentSalon)) throw new AccessDeniedException(s.getFullName() + " is in another salon");
            if (assignments.existsByLessonIdAndStudentUserId(lessonId, sid)) continue;
            assignments.save(LessonAssignment.builder()
                    .lessonId(lessonId).studentUserId(sid).salonId(studentSalon)
                    .assignedByUserId(p.getUserId()).assignedByName(p.getFullName())
                    .dueDate(dueDate).requirePractice(requirePractice).build());
            added++;
            told.add(sid);
        }
        String due = dueDate != null ? " Due " + dueDate.format(java.time.format.DateTimeFormatter.ofPattern("MMM d")) + "." : "";
        for (Long sid : told) {
            notifier.inbox(sid, "LESSON", "New lesson: " + l.getTitle(),
                    p.getFullName() + " assigned you a lesson." + due + (requirePractice ? " A practice video is asked for." : ""), "lessons");
        }
        Map<String, Object> m = lessonJson(l);
        m.put("newlyAssigned", added);
        return m;
    }

    // ------------------------------------------------------------------ student side

    @Transactional(readOnly = true)
    public List<Map<String, Object>> myAssignments() {
        UserPrincipal p = access.current();
        return assignments.findByStudentUserIdOrderByCreatedAtDesc(p.getUserId()).stream()
                .filter(a -> com.vela.school.EnrolmentService.atSalon(a.getSalonId(), p.getSalonId()))
                .map(a -> {
                    Lesson l = lessons.findById(a.getLessonId()).orElse(null);
                    if (l == null) return null;
                    Map<String, Object> m = assignmentJson(a);
                    m.put("lesson", lessonJson(l));
                    return m;
                }).filter(Objects::nonNull).toList();
    }

    @Transactional
    public Map<String, Object> progress(Long assignmentId, Integer watchedSeconds, Boolean completed) {
        UserPrincipal p = access.current();
        LessonAssignment a = assignments.findById(assignmentId)
                .orElseThrow(() -> new IllegalArgumentException("Assignment not found"));
        if (!Objects.equals(a.getStudentUserId(), p.getUserId())) throw new AccessDeniedException("Not your lesson");
        if (watchedSeconds != null && watchedSeconds > a.getWatchedSeconds()) a.setWatchedSeconds(watchedSeconds);
        if (Boolean.TRUE.equals(completed) && a.getCompletedAt() == null) a.setCompletedAt(LocalDateTime.now());
        return assignmentJson(assignments.save(a));
    }

    @Transactional
    public Map<String, Object> submitPractice(Long assignmentId, String title, String videoId) {
        return submitPractice(assignmentId, title, videoId, null, null);
    }

    /** Practice is a video, or 1-6 photos, with what was practised (from the school's activity list). */
    @Transactional
    public Map<String, Object> submitPractice(Long assignmentId, String title, String videoId, List<String> photoIds, String activity) {
        UserPrincipal p = access.current();
        if (!isStudent(p)) throw new AccessDeniedException("Only students submit practice");
        billing.requireFeature(p, "ACADEMY");
        boolean hasVideo = videoId != null && !videoId.isBlank();
        List<String> photos = photoIds == null ? List.of() : photoIds.stream().filter(x -> x != null && !x.isBlank()).distinct().toList();
        if (!hasVideo && photos.isEmpty()) throw new IllegalArgumentException("Add a practice video or photos first");
        if (photos.size() > MAX_PRACTICE_PHOTOS) throw new IllegalArgumentException("Send at most " + MAX_PRACTICE_PHOTOS + " photos");
        if (hasVideo) {
            VideoAsset v = videos.findById(videoId).orElseThrow(() -> new IllegalArgumentException("Upload the video first"));
            if (v.getKind() != VideoAsset.Kind.PRACTICE || !Objects.equals(v.getOwnerUserId(), p.getUserId())) {
                throw new AccessDeniedException("Use a practice video you uploaded");
            }
            if (practice.existsByVideoId(videoId)) throw new IllegalArgumentException("This video was already submitted");
        }
        for (String ph : photos) {
            VideoAsset a = videos.findById(ph).orElseThrow(() -> new IllegalArgumentException("Upload the photo first"));
            if (a.getKind() != VideoAsset.Kind.PHOTO || !Objects.equals(a.getOwnerUserId(), p.getUserId())) {
                throw new AccessDeniedException("Use practice photos you uploaded");
            }
        }
        String act = activity == null || activity.isBlank() ? null : activity.trim();
        if (act != null && act.length() > 80) act = act.substring(0, 80);
        String name = title;
        if (assignmentId != null) {
            LessonAssignment a = assignments.findById(assignmentId)
                    .orElseThrow(() -> new IllegalArgumentException("Assignment not found"));
            if (!Objects.equals(a.getStudentUserId(), p.getUserId())) throw new AccessDeniedException("Not your lesson");
            if (name == null || name.isBlank()) {
                name = lessons.findById(a.getLessonId()).map(Lesson::getTitle).orElse("Practice");
            }
        }
        if ((name == null || name.isBlank()) && act != null) name = act;
        if (name == null || name.isBlank()) throw new IllegalArgumentException("Give the practice a title");
        PracticeSubmission saved = practice.save(PracticeSubmission.builder()
                .assignmentId(assignmentId).studentUserId(p.getUserId()).studentName(p.getFullName())
                .salonId(p.getSalonId()).title(name.trim().length() > 150 ? name.trim().substring(0, 150) : name.trim())
                .videoId(hasVideo ? videoId : null).photoIds(photos.isEmpty() ? null : String.join(",", photos)).activity(act).build());
        tellGraders(saved, assignmentId);
        return practiceJson(saved);
    }

    /** The instructor who gave the lesson, if they can still grade; otherwise everyone in the salon who can. */
    private void tellGraders(PracticeSubmission s, Long assignmentId) {
        Set<Long> to = new LinkedHashSet<>();
        Long assigner = assignmentId == null ? null
                : assignments.findById(assignmentId).map(LessonAssignment::getAssignedByUserId).orElse(null);
        List<User> graders = permissions.staffWith(s.getSalonId(), com.vela.roles.Permission.PRACTICE_GRADE);
        if (assigner != null && graders.stream().anyMatch(u -> assigner.equals(u.getUserId()))) to.add(assigner);
        else graders.forEach(u -> to.add(u.getUserId()));
        to.remove(s.getStudentUserId());
        for (Long id : to) {
            notifier.inbox(id, "PRACTICE", "Practice to grade",
                    s.getStudentName() + " sent \"" + s.getTitle() + "\" for grading.", "practice-review");
        }
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> myPractice() {
        UserPrincipal p = access.current();
        return practice.findByStudentUserIdOrderByCreatedAtDesc(p.getUserId()).stream()
                .filter(x -> com.vela.school.EnrolmentService.atSalon(x.getSalonId(), p.getSalonId())).map(this::practiceJson).toList();
    }

    // ------------------------------------------------------------------ grading

    @Transactional(readOnly = true)
    public List<Map<String, Object>> toGrade() {
        UserPrincipal p = grader();
        List<PracticeSubmission> list = AccessRules.isAdmin(p) && p.getSalonId() == null
                ? practice.findByStatusOrderByCreatedAtAsc(PracticeSubmission.Status.SUBMITTED)
                : practice.findBySalonIdAndStatusOrderByCreatedAtAsc(p.getSalonId(), PracticeSubmission.Status.SUBMITTED);
        return scope.filter(p, p.getSalonId(), list, PracticeSubmission::getStudentUserId).stream()
                .filter(s -> !Objects.equals(s.getStudentUserId(), p.getUserId()))
                .map(this::practiceJson).toList();
    }

    @Transactional
    public Map<String, Object> grade(Long submissionId, int grade, String feedback) {
        UserPrincipal p = grader();
        PracticeSubmission s = practice.findById(submissionId)
                .orElseThrow(() -> new IllegalArgumentException("Practice not found"));
        if (!sameSalon(p, s.getSalonId())) throw new AccessDeniedException("This practice belongs to another salon");
        if (Objects.equals(s.getStudentUserId(), p.getUserId())) throw new AccessDeniedException("You can't grade your own practice");
        if (grade < 1 || grade > 5) throw new IllegalArgumentException("Grade must be 1 to 5");
        if (feedback == null || feedback.isBlank()) throw new IllegalArgumentException("Please write feedback for the student");
        s.setGrade(grade);
        s.setFeedback(feedback.trim().length() > 1000 ? feedback.trim().substring(0, 1000) : feedback.trim());
        s.setStatus(PracticeSubmission.Status.GRADED);
        s.setGradedByUserId(p.getUserId());
        s.setGradedByName(p.getFullName());
        s.setGradedAt(LocalDateTime.now());
        PracticeSubmission saved = practice.save(s);
        // Graded practice of a listed activity counts toward the student's practical totals.
        serviceCounter.fromPractice(saved, p.getUserId(), p.getFullName());
        notifier.inbox(saved.getStudentUserId(), "PRACTICE", "Practice graded: " + grade + " of 5",
                p.getFullName() + " graded \"" + saved.getTitle() + "\". Open Practice to read the feedback.", "practice");
        return practiceJson(saved);
    }

    // ------------------------------------------------------------------ storage self-test (admin)

    /**
     * Writes a tiny file to video storage, reads it back and deletes it, so an admin can see
     * from the app that SeaweedFS (or the local folder) really works on this server.
     */
    public Map<String, Object> storageSelfTest() {
        UserPrincipal p = access.current();
        if (!AccessRules.isAdmin(p)) throw new AccessDeniedException("Only admins can test video storage");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("store", store.describe());
        String key = "healthcheck/" + UUID.randomUUID();
        byte[] probe = ("vela-storage-check " + System.currentTimeMillis()).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        long started = System.currentTimeMillis();
        try {
            store.put(key, new java.io.ByteArrayInputStream(probe), probe.length, "text/plain");
            byte[] back;
            try (InputStream in = store.open(key, 0, probe.length - 1)) {
                back = in.readAllBytes();
            }
            boolean same = java.util.Arrays.equals(probe, back);
            m.put("ok", same);
            if (!same) m.put("error", "The file read back did not match what was written");
        } catch (Exception e) {
            m.put("ok", false);
            m.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
            log.warn("Video storage self-test failed on {}: {}", store.describe(), e.toString());
        } finally {
            try {
                store.delete(key);
            } catch (Exception ignored) {
                // nothing to clean up if the write failed
            }
        }
        m.put("millis", System.currentTimeMillis() - started);
        m.put("maxUploadMb", MAX_VIDEO_BYTES / (1024 * 1024));
        return m;
    }

    // ------------------------------------------------------------------ JSON shapes

    private Map<String, Object> videoJson(VideoAsset v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", v.getId());
        m.put("kind", v.getKind());
        m.put("sizeBytes", v.getSizeBytes());
        m.put("durationSeconds", v.getDurationSeconds());
        m.put("streamPath", "/academy/videos/" + v.getId() + "/stream");
        if (v.getKind() == VideoAsset.Kind.FILE || v.getKind() == VideoAsset.Kind.PHOTO || v.getKind() == VideoAsset.Kind.COURSE_FILE) {
            m.put("fileName", v.getFileName());
            m.put("contentType", v.getContentType());
        }
        return m;
    }

    private Map<String, Object> lessonJson(Lesson l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", l.getId());
        m.put("title", l.getTitle());
        m.put("description", l.getDescription());
        m.put("salonId", l.getSalonId());
        m.put("createdByName", l.getCreatedByName());
        m.put("createdAt", l.getCreatedAt());
        m.put("assignedCount", assignments.countByLessonId(l.getId()));
        if (l.getVideoId() != null) videos.findById(l.getVideoId()).ifPresent(v -> m.put("video", videoJson(v)));
        List<Map<String, Object>> files = new ArrayList<>();
        for (String id : l.fileIdList()) videos.findById(id).ifPresent(v -> files.add(videoJson(v)));
        m.put("files", files);
        return m;
    }

    private Map<String, Object> assignmentJson(LessonAssignment a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("lessonId", a.getLessonId());
        m.put("assignedByName", a.getAssignedByName());
        m.put("dueDate", a.getDueDate());
        m.put("requirePractice", a.getRequirePractice());
        m.put("watchedSeconds", a.getWatchedSeconds());
        m.put("completed", a.getCompletedAt() != null);
        m.put("completedAt", a.getCompletedAt());
        m.put("assignedAt", a.getCreatedAt());
        return m;
    }

    private Map<String, Object> practiceJson(PracticeSubmission s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("assignmentId", s.getAssignmentId());
        m.put("studentName", s.getStudentName());
        m.put("title", s.getTitle());
        m.put("status", s.getStatus());
        m.put("grade", s.getGrade());
        m.put("feedback", s.getFeedback());
        m.put("gradedByName", s.getGradedByName());
        m.put("gradedAt", s.getGradedAt());
        m.put("submittedAt", s.getCreatedAt());
        if (s.getVideoId() != null) videos.findById(s.getVideoId()).ifPresent(v -> m.put("video", videoJson(v)));
        List<Map<String, Object>> photos = new ArrayList<>();
        for (String id : s.photoIdList()) videos.findById(id).ifPresent(v -> photos.add(videoJson(v)));
        m.put("photos", photos);
        m.put("activity", s.getActivity());
        return m;
    }

    // ------------------------------------------------------------------ practice activity list

    /** Suggested list every school starts with; each school can change it. */
    public static final List<String> DEFAULT_ACTIVITIES = List.of(
            "Roller set", "Perm wrap", "Blow-dry", "Upstyle", "Women's haircut", "Men's haircut",
            "Finger waves", "Wet set", "Colour application", "Highlights / foils", "Mock consultation", "State board prep");

    /** The school's practice activity list (the suggested one until the school changes it). */
    @Transactional(readOnly = true)
    public Map<String, Object> activities(Long salonId) {
        UserPrincipal p = access.current();
        Long salon = AccessRules.isAdmin(p) && salonId != null ? salonId : p.getSalonId();
        List<PracticeActivity> rows = salon == null ? List.of() : activityRepo.findBySalonIdOrderBySortOrderAscIdAsc(salon);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", salon);
        m.put("custom", !rows.isEmpty());
        m.put("activities", rows.isEmpty() ? DEFAULT_ACTIVITIES : rows.stream().map(PracticeActivity::getName).toList());
        Map<String, Integer> goals = new LinkedHashMap<>();
        for (PracticeActivity a : rows) if (a.getGoal() != null) goals.put(a.getName(), a.getGoal());
        m.put("goals", goals);
        m.put("canEdit", salon != null && AccessRules.can(p, com.vela.roles.Permission.LESSONS_MANAGE));
        return m;
    }

    /** Replaces the school's list; an empty list goes back to the suggested one. */
    @Transactional
    public Map<String, Object> saveActivities(List<String> names) {
        return saveActivities(names, null);
    }

    /** Replaces the school's list and its practical goals (name to count; missing or 0 = no goal). */
    @Transactional
    public Map<String, Object> saveActivities(List<String> names, Map<String, Integer> goals) {
        UserPrincipal p = lessonManager();
        Long salon = p.getSalonId();
        if (salon == null) throw new IllegalArgumentException("The activity list belongs to a salon");
        List<String> clean = new ArrayList<>();
        for (String n : names == null ? List.<String>of() : names) {
            String x = n == null ? "" : n.trim().replaceAll("\\s+", " ");
            if (x.isEmpty()) continue;
            if (x.length() > 80) throw new IllegalArgumentException("Keep each activity under 80 characters");
            if (clean.stream().noneMatch(c -> c.equalsIgnoreCase(x))) clean.add(x);
        }
        if (clean.size() > 60) throw new IllegalArgumentException("Keep the list to 60 activities or fewer");
        activityRepo.deleteBySalonId(salon);
        Map<String, Integer> goalByName = new HashMap<>();
        if (goals != null) goals.forEach((k, v) -> {
            if (k == null || v == null || v <= 0) return;
            if (v > 10000) throw new IllegalArgumentException("Keep each goal at 10,000 or less");
            goalByName.put(k.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT), v);
        });
        for (int i = 0; i < clean.size(); i++) {
            activityRepo.save(PracticeActivity.builder().salonId(salon).name(clean.get(i)).sortOrder(i)
                    .goal(goalByName.get(clean.get(i).toLowerCase(Locale.ROOT))).build());
        }
        return activities(null);
    }
}
