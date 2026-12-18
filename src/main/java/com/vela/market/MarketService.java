package com.vela.market;

import com.vela.academy.ClassService;
import com.vela.academy.VideoAsset;
import com.vela.academy.VideoAssetRepository;
import com.vela.academy.VideoLinkSigner;
import com.vela.entity.*;
import com.vela.notify.Notifier;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.school.StudentScope;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import com.vela.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * The Vela Muse marketplace: courses (category, sub-category, level, numbered steps) from Vela Muse and approved
 * educators, educators' services, schools adding courses to their Academy and assigning them, and the Admin's review.
 * Payments and educator payouts live in {@link MarketPayments}.
 */
@Service
@RequiredArgsConstructor
public class MarketService {

    static final int MAX_STEPS = 60;
    static final int MAX_STEP_FILES = 10;
    static final int DEFAULT_FEE = 20;

    private final CourseRepository courses;
    private final CourseStepRepository steps;
    private final CoursePurchaseRepository purchases;
    private final CourseEnrolmentRepository enrolments;
    private final SchoolCourseRepository schoolCourses;
    private final MarketCategoryRepository categories;
    private final EducatorRepository educators;
    private final EducatorOfferRepository offers;
    private final OfferRequestRepository requests;
    private final MarketSettingsRepository settingsRepo;
    private final CourseAccess rules;
    private final VideoAssetRepository media;
    private final VideoLinkSigner signer;
    private final UserRepository users;
    private final SalonRepository salons;
    private final AccessRules access;
    private final StudentScope scope;
    private final ClassService classService;
    private final Notifier notifier;
    private final AuditLogService audit;

    // ================================================================== who is who

    UserPrincipal viewer() {
        UserPrincipal p = access.current();
        if (!rules.mayBrowse(p)) throw new AccessDeniedException("The marketplace is for salons, schools and educators");
        return p;
    }

    UserPrincipal admin() {
        UserPrincipal p = access.current();
        if (!AccessRules.isAdmin(p)) throw new AccessDeniedException("Only the Admin can do this");
        return p;
    }

    UserPrincipal publisher() {
        UserPrincipal p = access.current();
        if (!rules.isPublisher(p)) throw new AccessDeniedException("Only approved educators and the Admin can publish courses");
        return p;
    }

    /** Adding courses to a school's Academy and assigning them (same as lessons). */
    UserPrincipal teacher() {
        UserPrincipal p = access.current();
        if (p.getSalonId() == null || !AccessRules.can(p, Permission.LESSONS_MANAGE)) {
            throw new AccessDeniedException("Your role doesn't allow adding or assigning courses");
        }
        return p;
    }

    static boolean mayBuyForSchool(UserPrincipal p) {
        return p.getSalonId() != null && AccessRules.has(p, Role.ROLE_MANAGER);
    }

    Course course(Long id) {
        return courses.findById(id == null ? -1 : id).orElseThrow(() -> new IllegalArgumentException("Course not found"));
    }

    Course owned(UserPrincipal p, Long id) {
        Course c = course(id);
        if (!rules.owns(p, c)) throw new AccessDeniedException("This course belongs to someone else");
        return c;
    }

    String salonName(Long id) {
        return id == null ? null : salons.findById(id).map(Salon::getName).orElse(null);
    }

    public MarketSettings settings() {
        return settingsRepo.findById(MarketSettings.SINGLETON_ID).orElseGet(() ->
                MarketSettings.builder().id(MarketSettings.SINGLETON_ID).platformFeePercent(DEFAULT_FEE).build());
    }

    public int feePercentFor(Educator e) {
        if (e != null && e.getFeePercent() != null) return e.getFeePercent();
        Integer d = settings().getPlatformFeePercent();
        return d == null ? DEFAULT_FEE : d;
    }

    List<Long> adminIds() {
        return users.findByRole(Role.ROLE_ADMIN).stream().filter(User::isActive).map(User::getUserId).toList();
    }

    void log(String action, String what, String type, Long id, String name, UserPrincipal by) {
        try {
            audit.log(AuditOperationType.UPDATE, AuditCategory.STUDIO_MANAGEMENT, action, what, by.getUserId(), by.getEmail(), by.getFullName(),
                    by.getActiveRole() == null ? null : by.getActiveRole().name(), type, String.valueOf(id), name, null, null, true);
        } catch (RuntimeException ignored) {
            // The change is saved; a missing log line must not undo it.
        }
    }

    static String clip(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty()) return null;
        return t.length() > max ? t.substring(0, max) : t;
    }

    static String need(String s, int max, String message) {
        String t = clip(s, max);
        if (t == null) throw new IllegalArgumentException(message);
        return t;
    }

    // ================================================================== categories

    @Transactional(readOnly = true)
    public List<Map<String, Object>> categoryTree(boolean all) {
        List<MarketCategory> list = categories.findAllByOrderBySortOrderAscIdAsc();
        List<Map<String, Object>> out = new ArrayList<>();
        for (MarketCategory c : list) {
            if (c.getParentId() != null || (!all && !Boolean.TRUE.equals(c.getActive()))) continue;
            Map<String, Object> m = catJson(c);
            m.put("subs", list.stream().filter(s -> Objects.equals(s.getParentId(), c.getId()))
                    .filter(s -> all || Boolean.TRUE.equals(s.getActive())).map(this::catJson).toList());
            out.add(m);
        }
        return out;
    }

    Map<String, Object> catJson(MarketCategory c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("name", c.getName());
        m.put("parentId", c.getParentId());
        m.put("active", Boolean.TRUE.equals(c.getActive()));
        m.put("sortOrder", c.getSortOrder());
        return m;
    }

    public record CategoryInput(String name, Long parentId, Boolean active, Integer sortOrder) {}

    @Transactional
    public Map<String, Object> saveCategory(Long id, CategoryInput in) {
        UserPrincipal p = admin();
        MarketCategory c = id == null ? MarketCategory.builder().active(true).build()
                : categories.findById(id).orElseThrow(() -> new IllegalArgumentException("Category not found"));
        String name = need(in.name(), 80, "Give the category a name");
        Long parent = id == null ? in.parentId() : c.getParentId();
        if (parent != null) {
            MarketCategory top = categories.findById(parent).orElseThrow(() -> new IllegalArgumentException("Parent category not found"));
            if (top.getParentId() != null) throw new IllegalArgumentException("Sub-categories go under a main category");
        }
        boolean clash = categories.findAll().stream().anyMatch(x -> !Objects.equals(x.getId(), id)
                && Objects.equals(x.getParentId(), parent) && x.getName().equalsIgnoreCase(name));
        if (clash) throw new IllegalArgumentException("\"" + name + "\" is already there");
        c.setName(name);
        c.setParentId(parent);
        if (in.active() != null) c.setActive(in.active());
        if (in.sortOrder() != null) c.setSortOrder(in.sortOrder());
        else if (c.getSortOrder() == null) c.setSortOrder((int) categories.count() + 1);
        c = categories.save(c);
        log(id == null ? "MARKET_CATEGORY_ADDED" : "MARKET_CATEGORY_CHANGED", "Category " + name, "MarketCategory", c.getId(), name, p);
        return catJson(c);
    }

    String catName(Long id) {
        return id == null ? null : categories.findById(id).map(MarketCategory::getName).orElse(null);
    }

    // ================================================================== browsing

    public record Filter(String q, Long categoryId, Long subCategoryId, Course.Level level, Course.Access access, Long educatorId) {}

    @Transactional(readOnly = true)
    public Map<String, Object> home() {
        UserPrincipal p = viewer();
        Educator e = rules.educatorOf(p.getUserId());
        Map<String, Object> me = new LinkedHashMap<>();
        me.put("isAdmin", AccessRules.isAdmin(p));
        me.put("educatorStatus", e == null ? null : e.getStatus());
        me.put("educatorId", e == null ? null : e.getId());
        me.put("isPublisher", rules.isPublisher(p));
        me.put("planIncludes", rules.planIncludes(p));
        me.put("canBuyForSchool", mayBuyForSchool(p));
        me.put("canTeach", p.getSalonId() != null && AccessRules.can(p, Permission.LESSONS_MANAGE));
        me.put("salonName", salonName(p.getSalonId()));
        me.put("isStudent", AccessRules.has(p, Role.ROLE_STUDENT));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("me", me);
        m.put("categories", categoryTree(false));
        m.put("levels", List.of(Map.of("value", "BEGINNER", "label", "Beginner"), Map.of("value", "INTERMEDIATE", "label", "Intermediate"),
                Map.of("value", "ADVANCED", "label", "Advanced")));
        m.put("courseCount", courses.countByStatus(Course.Status.PUBLISHED));
        m.put("myCourses", enrolments.findByUserIdOrderByIdDesc(p.getUserId()).size());
        if (AccessRules.isAdmin(p)) {
            m.put("toReview", courses.countByStatus(Course.Status.IN_REVIEW));
            m.put("applications", educators.findAllByOrderByIdDesc().stream().filter(x -> x.getStatus() == Educator.Status.APPLIED).count());
        }
        if (e != null) m.put("newRequests", requests.countByEducatorIdAndStatus(e.getId(), OfferRequest.Status.NEW));
        return m;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> browse(Filter f) {
        UserPrincipal p = viewer();
        String q = f.q() == null ? "" : f.q().trim().toLowerCase(Locale.ROOT);
        Map<Long, String> eduNames = educators.findAll().stream().collect(Collectors.toMap(Educator::getId, Educator::getDisplayName));
        return courses.findByStatusOrderByPublishedAtDesc(Course.Status.PUBLISHED).stream()
                .filter(c -> f.categoryId() == null || Objects.equals(c.getCategoryId(), f.categoryId()))
                .filter(c -> f.subCategoryId() == null || Objects.equals(c.getSubCategoryId(), f.subCategoryId()))
                .filter(c -> f.level() == null || c.getLevel() == f.level())
                .filter(c -> f.access() == null || c.getAccess() == f.access())
                .filter(c -> f.educatorId() == null || Objects.equals(c.getEducatorId(), f.educatorId()))
                .filter(c -> q.isEmpty() || (c.getTitle() + " " + Objects.toString(c.getSummary(), "") + " "
                        + Objects.toString(catName(c.getCategoryId()), "") + " " + Objects.toString(catName(c.getSubCategoryId()), "") + " "
                        + (c.getEducatorId() == null ? "Vela Muse" : eduNames.getOrDefault(c.getEducatorId(), ""))).toLowerCase(Locale.ROOT).contains(q))
                .map(c -> card(c, p)).toList();
    }

    String coverUrl(String id) {
        if (id == null) return null;
        long exp = signer.expiry();
        return "/academy/videos/" + id + "/stream?exp=" + exp + "&sig=" + signer.sign(id, exp);
    }

    String educatorName(Course c) {
        if (c.getEducatorId() == null) return "Vela Muse";
        return educators.findById(c.getEducatorId()).map(Educator::getDisplayName).orElse("Educator");
    }

    static String accessLabel(Course c) {
        return switch (c.getAccess()) {
            case FREE -> "Free";
            case PLAN -> "Included in a plan";
            case PAID -> c.getPrice() == null ? "Paid" : String.format(Locale.US, "$%.2f", c.getPrice());
        };
    }

    static String levelLabel(Course.Level l) {
        if (l == null) return null;
        return switch (l) {
            case BEGINNER -> "Beginner";
            case INTERMEDIATE -> "Intermediate";
            case ADVANCED -> "Advanced";
        };
    }

    static String statusLabel(Course.Status s) {
        return switch (s) {
            case DRAFT -> "Draft";
            case IN_REVIEW -> "Waiting for review";
            case PUBLISHED -> "Published";
            case SENT_BACK -> "Sent back";
            case ARCHIVED -> "Retired";
        };
    }

    int totalSeconds(List<CourseStep> list) {
        int t = 0;
        for (CourseStep s : list) {
            if (s.getVideoId() == null) continue;
            Integer d = media.findById(s.getVideoId()).map(VideoAsset::getDurationSeconds).orElse(null);
            if (d != null) t += d;
        }
        return t;
    }

    Map<String, Object> card(Course c, UserPrincipal p) {
        List<CourseStep> list = steps.findByCourseIdOrderByPositionAsc(c.getId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("title", c.getTitle());
        m.put("summary", c.getSummary());
        m.put("categoryId", c.getCategoryId());
        m.put("category", catName(c.getCategoryId()));
        m.put("subCategoryId", c.getSubCategoryId());
        m.put("subCategory", catName(c.getSubCategoryId()));
        m.put("level", c.getLevel());
        m.put("levelLabel", levelLabel(c.getLevel()));
        m.put("access", c.getAccess());
        m.put("accessLabel", accessLabel(c));
        m.put("price", c.getPrice());
        m.put("educatorId", c.getEducatorId());
        m.put("educatorName", educatorName(c));
        m.put("steps", list.size());
        m.put("minutes", (totalSeconds(list) + 59) / 60);
        m.put("coverUrl", coverUrl(c.getCoverId()));
        m.put("coverId", c.getCoverId());
        m.put("status", c.getStatus());
        m.put("statusLabel", statusLabel(c.getStatus()));
        if (p != null) {
            String why = rules.accessReason(p, c);
            m.put("canOpen", why != null);
            m.put("accessReason", why);
            enrolments.findByCourseIdAndUserId(c.getId(), p.getUserId()).ifPresent(e -> {
                long done = list.stream().filter(s -> e.doneSet().contains(s.getId())).count();
                m.put("progress", Map.of("done", done, "total", list.size(), "completed", e.getCompletedAt() != null));
            });
        }
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(Long id) {
        UserPrincipal p = viewer();
        Course c = course(id);
        boolean owner = rules.owns(p, c);
        boolean open = c.getStatus() == Course.Status.PUBLISHED || owner || rules.canOpen(p, c);
        if (!open) throw new IllegalArgumentException("This course isn't available");
        Map<String, Object> m = card(c, p);
        m.put("description", c.getDescription());
        m.put("isOwner", owner);
        m.put("reviewNote", owner ? c.getReviewNote() : null);
        CourseEnrolment en = enrolments.findByCourseIdAndUserId(c.getId(), p.getUserId()).orElse(null);
        Set<Long> done = en == null ? Set.of() : en.doneSet();
        List<Map<String, Object>> list = new ArrayList<>();
        for (CourseStep s : steps.findByCourseIdOrderByPositionAsc(c.getId())) {
            Map<String, Object> st = new LinkedHashMap<>();
            st.put("id", s.getId());
            st.put("position", s.getPosition());
            st.put("title", s.getTitle());
            st.put("hasVideo", s.getVideoId() != null);
            st.put("minutes", s.getVideoId() == null ? 0 : (media.findById(s.getVideoId()).map(VideoAsset::getDurationSeconds).orElse(0) + 59) / 60);
            st.put("files", s.fileIdList().size());
            st.put("hasText", s.getBody() != null && !s.getBody().isBlank());
            st.put("preview", Boolean.TRUE.equals(s.getPreview()));
            st.put("canOpen", rules.canOpenStep(p, c, s));
            st.put("done", done.contains(s.getId()));
            list.add(st);
        }
        m.put("stepList", list);
        m.put("enrolled", en != null);
        if (en != null) {
            m.put("assignedByName", en.getAssignedByName());
            m.put("dueDate", en.getDueDate());
        }
        // How to get it
        Map<String, Object> get = new LinkedHashMap<>();
        get.put("bought", rules.bought(p, c.getId()));
        get.put("planIncludes", c.getAccess() == Course.Access.PLAN && rules.planIncludes(p));
        get.put("canBuy", c.getAccess() == Course.Access.PAID && c.getStatus() == Course.Status.PUBLISHED && !owner);
        get.put("canBuyForSchool", c.getAccess() == Course.Access.PAID && mayBuyForSchool(p) && !rules.boughtForSalon(p.getSalonId(), c.getId()));
        get.put("boughtForSchool", rules.boughtForSalon(p.getSalonId(), c.getId()));
        m.put("get", get);
        // The school's Academy
        if (p.getSalonId() != null) {
            Map<String, Object> school = new LinkedHashMap<>();
            school.put("name", salonName(p.getSalonId()));
            school.put("inAcademy", schoolCourses.findBySalonIdAndCourseId(p.getSalonId(), c.getId()).isPresent());
            boolean teach = AccessRules.can(p, Permission.LESSONS_MANAGE);
            school.put("canAdd", teach && schoolMayUse(p, c));
            school.put("canTeach", teach);
            m.put("school", school);
        }
        if (c.getEducatorId() != null) {
            educators.findById(c.getEducatorId()).ifPresent(e -> m.put("educator", educatorBrief(e)));
        }
        return m;
    }

    /** A school may add a course to its Academy when it's free, its plan includes it, or it was bought for the school. */
    boolean schoolMayUse(UserPrincipal p, Course c) {
        if (c.getStatus() != Course.Status.PUBLISHED) return false;
        return switch (c.getAccess()) {
            case FREE -> true;
            case PLAN -> rules.planIncludes(p);
            case PAID -> rules.boughtForSalon(p.getSalonId(), c.getId()) || AccessRules.isAdmin(p);
        };
    }

    @Transactional(readOnly = true)
    public Map<String, Object> step(Long courseId, Long stepId) {
        UserPrincipal p = viewer();
        Course c = course(courseId);
        CourseStep s = steps.findById(stepId == null ? -1 : stepId).filter(x -> Objects.equals(x.getCourseId(), c.getId()))
                .orElseThrow(() -> new IllegalArgumentException("Step not found"));
        if (!rules.canOpenStep(p, c, s)) throw new AccessDeniedException("Get this course to open this step");
        return stepJson(s, true);
    }

    Map<String, Object> stepJson(CourseStep s, boolean full) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("position", s.getPosition());
        m.put("title", s.getTitle());
        m.put("preview", Boolean.TRUE.equals(s.getPreview()));
        if (full) {
            m.put("body", s.getBody());
            if (s.getVideoId() != null) {
                VideoAsset v = media.findById(s.getVideoId()).orElse(null);
                Map<String, Object> vid = new LinkedHashMap<>();
                vid.put("id", s.getVideoId());
                vid.put("durationSeconds", v == null ? null : v.getDurationSeconds());
                vid.put("streamPath", "/academy/videos/" + s.getVideoId() + "/stream");
                m.put("video", vid);
            } else {
                m.put("video", null);
            }
            List<Map<String, Object>> files = new ArrayList<>();
            for (String f : s.fileIdList()) {
                media.findById(f).ifPresent(v -> {
                    Map<String, Object> x = new LinkedHashMap<>();
                    x.put("id", v.getId());
                    x.put("fileName", v.getFileName());
                    x.put("contentType", v.getContentType());
                    x.put("sizeBytes", v.getSizeBytes());
                    x.put("streamPath", "/academy/videos/" + v.getId() + "/stream");
                    files.add(x);
                });
            }
            m.put("files", files);
        }
        return m;
    }

    // ================================================================== taking a course

    @Transactional
    public Map<String, Object> start(Long courseId) {
        UserPrincipal p = viewer();
        Course c = course(courseId);
        if (!rules.canOpen(p, c)) throw new AccessDeniedException("Get this course first");
        CourseEnrolment e = enrolments.findByCourseIdAndUserId(c.getId(), p.getUserId()).orElseGet(() -> enrolments.save(
                CourseEnrolment.builder().courseId(c.getId()).userId(p.getUserId()).salonId(p.getSalonId())
                        .source(CourseEnrolment.Source.SELF).build()));
        e.setLastOpenedAt(LocalDateTime.now());
        enrolments.save(e);
        return detail(courseId);
    }

    @Transactional
    public Map<String, Object> markStep(Long courseId, Long stepId, boolean done) {
        UserPrincipal p = viewer();
        Course c = course(courseId);
        if (!rules.canOpen(p, c)) throw new AccessDeniedException("Get this course first");
        List<CourseStep> list = steps.findByCourseIdOrderByPositionAsc(c.getId());
        if (list.stream().noneMatch(s -> s.getId().equals(stepId))) throw new IllegalArgumentException("Step not found");
        CourseEnrolment e = enrolments.findByCourseIdAndUserId(c.getId(), p.getUserId()).orElseGet(() ->
                CourseEnrolment.builder().courseId(c.getId()).userId(p.getUserId()).salonId(p.getSalonId())
                        .source(CourseEnrolment.Source.SELF).build());
        Set<Long> set = e.doneSet();
        if (done) set.add(stepId);
        else set.remove(stepId);
        set.retainAll(list.stream().map(CourseStep::getId).collect(Collectors.toSet()));
        e.setDoneStepIds(set.stream().map(String::valueOf).collect(Collectors.joining(",")));
        e.setLastOpenedAt(LocalDateTime.now());
        boolean wasDone = e.getCompletedAt() != null;
        boolean allDone = !list.isEmpty() && set.size() == list.size();
        e.setCompletedAt(allDone ? (wasDone ? e.getCompletedAt() : LocalDateTime.now()) : null);
        enrolments.save(e);
        if (allDone && !wasDone && e.getAssignedByUserId() != null) {
            notifier.inbox(e.getAssignedByUserId(), "LESSON", "Course finished",
                    p.getFullName() + " finished \"" + c.getTitle() + "\".", "market");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("done", set.size());
        m.put("total", list.size());
        m.put("completed", allDone);
        m.put("message", allDone && !wasDone ? "Course finished. Well done!" : done ? "Step done" : "Step not done");
        return m;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> mine() {
        UserPrincipal p = viewer();
        List<Map<String, Object>> out = new ArrayList<>();
        for (CourseEnrolment e : enrolments.findByUserIdOrderByIdDesc(p.getUserId())) {
            courses.findById(e.getCourseId()).ifPresent(c -> {
                Map<String, Object> m = card(c, p);
                m.put("source", e.getSource());
                m.put("assignedByName", e.getAssignedByName());
                m.put("dueDate", e.getDueDate());
                m.put("completedAt", e.getCompletedAt());
                out.add(m);
            });
        }
        return out;
    }

    // ================================================================== a school's Academy

    @Transactional
    public Map<String, Object> addToSchool(Long courseId) {
        UserPrincipal p = teacher();
        Course c = course(courseId);
        if (!schoolMayUse(p, c)) {
            throw new IllegalArgumentException(c.getAccess() == Course.Access.PAID
                    ? "Buy this course for your school first"
                    : "Your school's plan doesn't include marketplace courses");
        }
        if (schoolCourses.findBySalonIdAndCourseId(p.getSalonId(), c.getId()).isEmpty()) {
            schoolCourses.save(SchoolCourse.builder().salonId(p.getSalonId()).courseId(c.getId()).addedByName(p.getFullName()).build());
            log("MARKET_COURSE_ADDED_TO_ACADEMY", "Added \"" + c.getTitle() + "\" to the Academy", "Course", c.getId(), c.getTitle(), p);
        }
        return Map.of("message", "Added to your Academy. Assign it to classes or students.", "courseId", c.getId());
    }

    @Transactional
    public Map<String, Object> removeFromSchool(Long courseId) {
        UserPrincipal p = teacher();
        schoolCourses.findBySalonIdAndCourseId(p.getSalonId(), courseId).ifPresent(schoolCourses::delete);
        return Map.of("message", "Removed from your Academy. Students who have it keep it.");
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> schoolCourses() {
        UserPrincipal p = teacher();
        List<Map<String, Object>> out = new ArrayList<>();
        for (SchoolCourse sc : schoolCourses.findBySalonIdOrderByIdDesc(p.getSalonId())) {
            courses.findById(sc.getCourseId()).ifPresent(c -> {
                Map<String, Object> m = card(c, p);
                List<CourseEnrolment> es = scope.filter(p, p.getSalonId(),
                        enrolments.findByCourseIdAndSalonIdOrderByIdDesc(c.getId(), p.getSalonId()).stream()
                                .filter(e -> e.getSource() == CourseEnrolment.Source.ASSIGNED).toList(), CourseEnrolment::getUserId);
                m.put("assigned", es.size());
                m.put("finished", es.stream().filter(e -> e.getCompletedAt() != null).count());
                m.put("addedByName", sc.getAddedByName());
                out.add(m);
            });
        }
        return out;
    }

    public record AssignInput(List<Long> studentIds, List<Long> classIds, LocalDate dueDate) {}

    @Transactional
    public Map<String, Object> assign(Long courseId, AssignInput in) {
        UserPrincipal p = teacher();
        Course c = course(courseId);
        if (schoolCourses.findBySalonIdAndCourseId(p.getSalonId(), c.getId()).isEmpty()) {
            throw new IllegalArgumentException("Add this course to your Academy first");
        }
        if (c.getStatus() != Course.Status.PUBLISHED) throw new IllegalArgumentException("This course isn't available any more");
        Set<Long> ids = new LinkedHashSet<>();
        if (in.studentIds() != null) {
            for (Long sid : in.studentIds()) {
                scope.check(p, p.getSalonId(), sid);
                ids.add(sid);
            }
        }
        if (in.classIds() != null && !in.classIds().isEmpty()) {
            ids.addAll(scope.filter(p, p.getSalonId(), classService.studentsOf(in.classIds(), p), x -> x));
        }
        if (ids.isEmpty()) throw new IllegalArgumentException("Pick at least one class or student");
        int added = 0;
        for (Long sid : ids) {
            User s = users.findById(sid).orElseThrow(() -> new IllegalArgumentException("Student not found"));
            if (!s.hasRole(Role.ROLE_STUDENT)) throw new IllegalArgumentException(s.getFullName() + " is not a student");
            Long studentSalon = s.getSalon() != null ? s.getSalon().getSalonId() : null;
            if (!Objects.equals(studentSalon, p.getSalonId())) throw new AccessDeniedException(s.getFullName() + " is at another school");
            CourseEnrolment e = enrolments.findByCourseIdAndUserId(c.getId(), sid).orElse(null);
            if (e != null && e.getSource() == CourseEnrolment.Source.ASSIGNED) continue;
            if (e == null) e = CourseEnrolment.builder().courseId(c.getId()).userId(sid).salonId(studentSalon).build();
            e.setSource(CourseEnrolment.Source.ASSIGNED);
            e.setAssignedByUserId(p.getUserId());
            e.setAssignedByName(p.getFullName());
            e.setDueDate(in.dueDate());
            enrolments.save(e);
            added++;
            String due = in.dueDate() != null ? " Due " + in.dueDate().format(java.time.format.DateTimeFormatter.ofPattern("MMM d")) + "." : "";
            notifier.inbox(sid, "LESSON", "New course: " + c.getTitle(), p.getFullName() + " gave you a course." + due, "market");
        }
        return Map.of("added", added, "message", added == 0 ? "They already have this course" : "Assigned to " + added + (added == 1 ? " student" : " students"));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> progress(Long courseId) {
        UserPrincipal p = teacher();
        Course c = course(courseId);
        List<CourseStep> list = steps.findByCourseIdOrderByPositionAsc(c.getId());
        Set<Long> stepIds = list.stream().map(CourseStep::getId).collect(Collectors.toSet());
        List<CourseEnrolment> es = scope.filter(p, p.getSalonId(),
                enrolments.findByCourseIdAndSalonIdOrderByIdDesc(c.getId(), p.getSalonId()), CourseEnrolment::getUserId);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (CourseEnrolment e : es) {
            User u = users.findById(e.getUserId()).orElse(null);
            if (u == null) continue;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("userId", u.getUserId());
            r.put("name", u.getFullName());
            r.put("isStudent", u.hasRole(Role.ROLE_STUDENT));
            r.put("source", e.getSource());
            long done = e.doneSet().stream().filter(stepIds::contains).count();
            r.put("done", done);
            r.put("total", list.size());
            r.put("completedAt", e.getCompletedAt());
            r.put("dueDate", e.getDueDate());
            r.put("overdue", e.getCompletedAt() == null && e.getDueDate() != null && e.getDueDate().isBefore(LocalDate.now()));
            r.put("assignedByName", e.getAssignedByName());
            r.put("lastOpenedAt", e.getLastOpenedAt());
            rows.add(r);
        }
        rows.sort(Comparator.comparing(r -> String.valueOf(r.get("name"))));
        Map<String, Object> m = card(c, p);
        m.put("people", rows);
        return m;
    }

    // ================================================================== educators

    public record ApplyInput(String displayName, String headline, String bio, String specialties, String website) {}

    @Transactional(readOnly = true)
    public Map<String, Object> educatorMe() {
        UserPrincipal p = access.current();
        Educator e = rules.educatorOf(p.getUserId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("educator", e == null ? null : educatorJson(e, true));
        m.put("isAdmin", AccessRules.isAdmin(p));
        m.put("suggestedName", p.getFullName());
        return m;
    }

    @Transactional
    public Map<String, Object> apply(ApplyInput in) {
        UserPrincipal p = access.current();
        Educator e = rules.educatorOf(p.getUserId());
        boolean isNew = e == null;
        if (e != null && e.getStatus() == Educator.Status.SUSPENDED) throw new IllegalArgumentException("Your educator account is paused. Please contact Vela Muse.");
        if (e == null) e = Educator.builder().userId(p.getUserId()).build();
        boolean reapply = !isNew && e.getStatus() == Educator.Status.DECLINED;
        e.setDisplayName(need(in.displayName(), 120, "Add the name people will see"));
        e.setHeadline(clip(in.headline(), 160));
        e.setBio(need(in.bio(), 2000, "Tell people about your experience"));
        e.setSpecialties(clip(in.specialties(), 400));
        String web = clip(in.website(), 300);
        if (web != null && !web.matches("(?i)https?://\\S+")) throw new IllegalArgumentException("Website must start with http:// or https://");
        e.setWebsite(web);
        if (isNew || reapply) {
            e.setStatus(Educator.Status.APPLIED);
            e.setReviewNote(null);
        }
        e = educators.save(e);
        if (isNew || reapply) {
            for (Long a : adminIds()) {
                notifier.inbox(a, "MARKET", "New educator application", e.getDisplayName() + " wants to publish courses.", "market");
            }
        }
        Map<String, Object> m = educatorJson(e, true);
        m.put("message", isNew || reapply ? "Application sent. Vela Muse will review it." : "Profile saved");
        return m;
    }

    Map<String, Object> educatorBrief(Educator e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("displayName", e.getDisplayName());
        m.put("headline", e.getHeadline());
        m.put("specialties", e.getSpecialties());
        return m;
    }

    Map<String, Object> educatorJson(Educator e, boolean full) {
        Map<String, Object> m = educatorBrief(e);
        m.put("bio", e.getBio());
        m.put("website", e.getWebsite());
        if (full) {
            m.put("userId", e.getUserId());
            m.put("status", e.getStatus());
            m.put("reviewNote", e.getReviewNote());
            m.put("answeredByName", e.getAnsweredByName());
            m.put("answeredAt", e.getAnsweredAt());
            m.put("createdAt", e.getCreatedAt());
            m.put("payoutsReady", Boolean.TRUE.equals(e.getPayoutsReady()));
            m.put("hasStripeAccount", e.getStripeAccountId() != null);
            m.put("feePercent", feePercentFor(e));
            m.put("ownFee", e.getFeePercent());
            users.findById(e.getUserId()).ifPresent(u -> m.put("email", u.getEmail()));
        }
        return m;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> approvedEducators() {
        UserPrincipal p = viewer();
        return educators.findByStatusOrderByDisplayNameAsc(Educator.Status.APPROVED).stream().map(e -> {
            Map<String, Object> m = educatorJson(e, false);
            m.put("courses", courses.findByEducatorIdOrderByIdDesc(e.getId()).stream().filter(c -> c.getStatus() == Course.Status.PUBLISHED).count());
            m.put("services", offers.findByEducatorIdOrderByIdDesc(e.getId()).stream().filter(o -> Boolean.TRUE.equals(o.getActive())).count());
            return m;
        }).toList();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> educatorProfile(Long id) {
        UserPrincipal p = viewer();
        Educator e = educators.findById(id == null ? -1 : id).orElseThrow(() -> new IllegalArgumentException("Educator not found"));
        if (e.getStatus() != Educator.Status.APPROVED && !AccessRules.isAdmin(p) && !Objects.equals(e.getUserId(), p.getUserId())) {
            throw new IllegalArgumentException("Educator not found");
        }
        Map<String, Object> m = educatorJson(e, AccessRules.isAdmin(p));
        m.put("courses", courses.findByEducatorIdOrderByIdDesc(e.getId()).stream()
                .filter(c -> c.getStatus() == Course.Status.PUBLISHED).map(c -> card(c, p)).toList());
        m.put("services", offers.findByEducatorIdOrderByIdDesc(e.getId()).stream()
                .filter(o -> Boolean.TRUE.equals(o.getActive())).map(o -> offerJson(o, e)).toList());
        return m;
    }

    // ---- Admin: applications

    @Transactional(readOnly = true)
    public List<Map<String, Object>> allEducators() {
        admin();
        return educators.findAllByOrderByIdDesc().stream().map(e -> {
            Map<String, Object> m = educatorJson(e, true);
            m.put("courses", courses.findByEducatorIdOrderByIdDesc(e.getId()).size());
            return m;
        }).toList();
    }

    public record NoteInput(String note) {}

    @Transactional
    public Map<String, Object> answerEducator(Long id, String action, String note) {
        UserPrincipal p = admin();
        Educator e = educators.findById(id == null ? -1 : id).orElseThrow(() -> new IllegalArgumentException("Educator not found"));
        String title;
        String body;
        switch (action) {
            case "approve", "restore" -> {
                e.setStatus(Educator.Status.APPROVED);
                title = "You're a Vela Muse educator";
                body = "You can now publish courses and list your services in the Marketplace.";
            }
            case "decline" -> {
                if (clip(note, 500) == null) throw new IllegalArgumentException("Say why, so they can apply again");
                e.setStatus(Educator.Status.DECLINED);
                title = "Educator application";
                body = "Your application wasn't approved: " + clip(note, 500);
            }
            case "suspend" -> {
                e.setStatus(Educator.Status.SUSPENDED);
                title = "Educator account paused";
                body = "Your educator account was paused" + (clip(note, 500) == null ? "." : ": " + clip(note, 500));
            }
            default -> throw new IllegalArgumentException("Unknown action");
        }
        e.setReviewNote(clip(note, 500));
        e.setAnsweredByName(p.getFullName());
        e.setAnsweredAt(LocalDateTime.now());
        educators.save(e);
        notifier.inbox(e.getUserId(), "MARKET", title, body, "market");
        log("MARKET_EDUCATOR_" + action.toUpperCase(Locale.ROOT), e.getDisplayName() + ": " + action, "Educator", e.getId(), e.getDisplayName(), p);
        Map<String, Object> m = educatorJson(e, true);
        m.put("message", switch (action) {
            case "approve" -> e.getDisplayName() + " is approved";
            case "restore" -> e.getDisplayName() + " can publish again";
            case "decline" -> "Declined";
            default -> "Paused. Their courses stay listed; they can't publish new ones.";
        });
        return m;
    }

    public record FeeInput(Integer feePercent) {}

    @Transactional
    public Map<String, Object> setEducatorFee(Long id, Integer fee) {
        UserPrincipal p = admin();
        Educator e = educators.findById(id == null ? -1 : id).orElseThrow(() -> new IllegalArgumentException("Educator not found"));
        if (fee != null && (fee < 0 || fee > 90)) throw new IllegalArgumentException("The fee must be between 0% and 90%");
        e.setFeePercent(fee);
        educators.save(e);
        log("MARKET_EDUCATOR_FEE", e.getDisplayName() + " fee " + (fee == null ? "default" : fee + "%"), "Educator", e.getId(), e.getDisplayName(), p);
        return educatorJson(e, true);
    }

    // ================================================================== publishing courses

    public record CourseInput(String title, String summary, String description, Long categoryId, Long subCategoryId,
                              Course.Level level, Course.Access access, Double price, String coverId) {}

    @Transactional(readOnly = true)
    public List<Map<String, Object>> teachCourses() {
        UserPrincipal p = publisher();
        Educator e = rules.educatorOf(p.getUserId());
        List<Course> list = AccessRules.isAdmin(p)
                ? courses.findAllByOrderByIdDesc().stream().filter(c -> c.getEducatorId() == null).toList()
                : courses.findByEducatorIdOrderByIdDesc(e.getId());
        return list.stream().map(c -> {
            Map<String, Object> m = card(c, null);
            m.put("reviewNote", c.getReviewNote());
            m.put("learners", enrolments.findByCourseId(c.getId()).size());
            m.put("sales", purchases.findByCourseIdOrderByIdDesc(c.getId()).stream().filter(x -> x.getStatus() == CoursePurchase.Status.PAID).count());
            return m;
        }).toList();
    }

    void checkMedia(UserPrincipal p, String id, VideoAsset.Kind kind, String what) {
        VideoAsset v = media.findById(id).orElseThrow(() -> new IllegalArgumentException("Upload the " + what + " first"));
        if (v.getKind() != kind) throw new IllegalArgumentException("That isn't a course " + what);
        if (!AccessRules.isAdmin(p) && !Objects.equals(v.getOwnerUserId(), p.getUserId())) {
            throw new AccessDeniedException("Use a " + what + " you uploaded");
        }
    }

    void applyCourse(UserPrincipal p, Course c, CourseInput in) {
        c.setTitle(need(in.title(), 150, "Give the course a title"));
        c.setSummary(clip(in.summary(), 300));
        c.setDescription(clip(in.description(), 4000));
        if (in.categoryId() != null) {
            MarketCategory cat = categories.findById(in.categoryId()).orElseThrow(() -> new IllegalArgumentException("Category not found"));
            if (cat.getParentId() != null) throw new IllegalArgumentException("Pick a main category");
        }
        if (in.subCategoryId() != null) {
            MarketCategory sub = categories.findById(in.subCategoryId()).orElseThrow(() -> new IllegalArgumentException("Sub-category not found"));
            if (!Objects.equals(sub.getParentId(), in.categoryId())) throw new IllegalArgumentException("That sub-category is under another category");
        }
        c.setCategoryId(in.categoryId());
        c.setSubCategoryId(in.subCategoryId());
        c.setLevel(in.level());
        Course.Access a = in.access() == null ? Course.Access.FREE : in.access();
        c.setAccess(a);
        if (a == Course.Access.PAID) {
            if (in.price() == null || in.price() < 1) throw new IllegalArgumentException("A paid course needs a price of at least $1");
            if (in.price() > 5000) throw new IllegalArgumentException("The price can be at most $5,000");
            c.setPrice(Math.round(in.price() * 100) / 100.0);
        } else {
            c.setPrice(null);
        }
        String cover = in.coverId() == null || in.coverId().isBlank() ? null : in.coverId();
        if (cover != null && !cover.equals(c.getCoverId())) {
            checkMedia(p, cover, VideoAsset.Kind.COURSE_FILE, "cover picture");
            String type = media.findById(cover).map(VideoAsset::getContentType).orElse("");
            if (!type.startsWith("image/")) throw new IllegalArgumentException("The cover must be a picture");
        }
        c.setCoverId(cover);
    }

    @Transactional
    public Map<String, Object> createCourse(CourseInput in) {
        UserPrincipal p = publisher();
        Educator e = AccessRules.isAdmin(p) ? null : rules.educatorOf(p.getUserId());
        Course c = Course.builder().createdByUserId(p.getUserId()).createdByName(p.getFullName())
                .educatorId(e == null ? null : e.getId()).status(Course.Status.DRAFT).access(Course.Access.FREE).build();
        applyCourse(p, c, in);
        c = courses.save(c);
        log("MARKET_COURSE_CREATED", "Course \"" + c.getTitle() + "\"", "Course", c.getId(), c.getTitle(), p);
        return teachDetail(c.getId());
    }

    @Transactional
    public Map<String, Object> updateCourse(Long id, CourseInput in) {
        UserPrincipal p = publisher();
        Course c = owned(p, id);
        Course.Access before = c.getAccess();
        Double priceBefore = c.getPrice();
        applyCourse(p, c, in);
        if (c.getStatus() == Course.Status.PUBLISHED && c.getEducatorId() != null && !AccessRules.isAdmin(p)
                && (c.getAccess() != before || !Objects.equals(c.getPrice(), priceBefore))) {
            if (c.getAccess() == Course.Access.PAID) requirePayouts(c);
        }
        courses.save(c);
        return teachDetail(c.getId());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> teachDetail(Long id) {
        UserPrincipal p = publisher();
        Course c = owned(p, id);
        Map<String, Object> m = card(c, null);
        m.put("description", c.getDescription());
        m.put("reviewNote", c.getReviewNote());
        m.put("createdByName", c.getCreatedByName());
        m.put("stepList", steps.findByCourseIdOrderByPositionAsc(c.getId()).stream().map(s -> stepJson(s, true)).toList());
        m.put("learners", enrolments.findByCourseId(c.getId()).size());
        return m;
    }

    public record StepInput(String title, String body, String videoId, List<String> fileIds, Boolean preview) {}

    void applyStep(UserPrincipal p, CourseStep s, StepInput in) {
        s.setTitle(need(in.title(), 150, "Give the step a title"));
        s.setBody(clip(in.body(), 4000));
        String video = in.videoId() == null || in.videoId().isBlank() ? null : in.videoId();
        if (video != null && !video.equals(s.getVideoId())) checkMedia(p, video, VideoAsset.Kind.COURSE_VIDEO, "video");
        s.setVideoId(video);
        List<String> files = in.fileIds() == null ? List.of() : in.fileIds().stream().filter(x -> x != null && !x.isBlank()).distinct().toList();
        if (files.size() > MAX_STEP_FILES) throw new IllegalArgumentException("A step can have at most " + MAX_STEP_FILES + " files");
        for (String f : files) {
            if (!s.fileIdList().contains(f)) checkMedia(p, f, VideoAsset.Kind.COURSE_FILE, "file");
        }
        s.setFileIds(files.isEmpty() ? null : String.join(",", files));
        if (video == null && files.isEmpty() && s.getBody() == null) throw new IllegalArgumentException("Add a video, a file or some instructions");
        s.setPreview(Boolean.TRUE.equals(in.preview()));
    }

    @Transactional
    public Map<String, Object> addStep(Long courseId, StepInput in) {
        UserPrincipal p = publisher();
        Course c = owned(p, courseId);
        List<CourseStep> list = steps.findByCourseIdOrderByPositionAsc(c.getId());
        if (list.size() >= MAX_STEPS) throw new IllegalArgumentException("A course can have at most " + MAX_STEPS + " steps");
        CourseStep s = CourseStep.builder().courseId(c.getId()).position(list.size() + 1).build();
        applyStep(p, s, in);
        steps.save(s);
        courses.save(c);
        return teachDetail(c.getId());
    }

    @Transactional
    public Map<String, Object> updateStep(Long courseId, Long stepId, StepInput in) {
        UserPrincipal p = publisher();
        Course c = owned(p, courseId);
        CourseStep s = steps.findById(stepId == null ? -1 : stepId).filter(x -> Objects.equals(x.getCourseId(), c.getId()))
                .orElseThrow(() -> new IllegalArgumentException("Step not found"));
        applyStep(p, s, in);
        steps.save(s);
        courses.save(c);
        return teachDetail(c.getId());
    }

    @Transactional
    public Map<String, Object> deleteStep(Long courseId, Long stepId) {
        UserPrincipal p = publisher();
        Course c = owned(p, courseId);
        CourseStep s = steps.findById(stepId == null ? -1 : stepId).filter(x -> Objects.equals(x.getCourseId(), c.getId()))
                .orElseThrow(() -> new IllegalArgumentException("Step not found"));
        if (c.getStatus() == Course.Status.PUBLISHED && steps.findByCourseIdOrderByPositionAsc(c.getId()).size() <= 1) {
            throw new IllegalArgumentException("A published course needs at least one step");
        }
        steps.delete(s);
        renumber(c.getId(), null);
        return teachDetail(c.getId());
    }

    public record OrderInput(List<Long> stepIds) {}

    @Transactional
    public Map<String, Object> reorder(Long courseId, List<Long> order) {
        UserPrincipal p = publisher();
        Course c = owned(p, courseId);
        renumber(c.getId(), order);
        return teachDetail(c.getId());
    }

    void renumber(Long courseId, List<Long> order) {
        List<CourseStep> list = new ArrayList<>(steps.findByCourseIdOrderByPositionAsc(courseId));
        if (order != null) {
            Map<Long, Integer> rank = new HashMap<>();
            for (int i = 0; i < order.size(); i++) rank.put(order.get(i), i);
            list.sort(Comparator.comparing(s -> rank.getOrDefault(s.getId(), Integer.MAX_VALUE)));
        }
        for (int i = 0; i < list.size(); i++) {
            list.get(i).setPosition(i + 1);
        }
        steps.saveAll(list);
    }

    void requirePayouts(Course c) {
        if (c.getEducatorId() == null) return;
        Educator e = educators.findById(c.getEducatorId()).orElse(null);
        if (e == null || !Boolean.TRUE.equals(e.getPayoutsReady())) {
            throw new IllegalArgumentException("Set up payouts first (Teach → Payouts), so your share of each sale can be paid to you");
        }
    }

    /** Educator: send for review. Admin (Vela Muse courses, or any course): publish now. */
    @Transactional
    public Map<String, Object> submit(Long id) {
        UserPrincipal p = publisher();
        Course c = owned(p, id);
        if (c.getStatus() == Course.Status.PUBLISHED) throw new IllegalArgumentException("It's already published");
        if (c.getCategoryId() == null) throw new IllegalArgumentException("Pick a category first");
        if (steps.findByCourseIdOrderByPositionAsc(c.getId()).isEmpty()) throw new IllegalArgumentException("Add at least one step first");
        if (c.getAccess() == Course.Access.PAID) requirePayouts(c);
        String msg;
        if (AccessRules.isAdmin(p)) {
            publishNow(c, p);
            msg = "Published. It's in the Marketplace now.";
        } else {
            Educator e = rules.educatorOf(p.getUserId());
            if (e == null || e.getStatus() != Educator.Status.APPROVED) throw new AccessDeniedException("Your educator account isn't approved");
            c.setStatus(Course.Status.IN_REVIEW);
            courses.save(c);
            for (Long a : adminIds()) {
                notifier.inbox(a, "MARKET", "Course to review", e.getDisplayName() + " sent \"" + c.getTitle() + "\" for review.", "market");
            }
            msg = "Sent for review. You'll be told when it's live.";
        }
        Map<String, Object> m = teachDetail(c.getId());
        m.put("message", msg);
        return m;
    }

    void publishNow(Course c, UserPrincipal by) {
        c.setStatus(Course.Status.PUBLISHED);
        c.setReviewNote(null);
        if (c.getPublishedAt() == null) c.setPublishedAt(LocalDateTime.now());
        courses.save(c);
        log("MARKET_COURSE_PUBLISHED", "Published \"" + c.getTitle() + "\"", "Course", c.getId(), c.getTitle(), by);
    }

    @Transactional
    public Map<String, Object> archive(Long id) {
        UserPrincipal p = publisher();
        Course c = owned(p, id);
        c.setStatus(Course.Status.ARCHIVED);
        courses.save(c);
        log("MARKET_COURSE_RETIRED", "Retired \"" + c.getTitle() + "\"", "Course", c.getId(), c.getTitle(), p);
        Map<String, Object> m = teachDetail(c.getId());
        m.put("message", "Retired. It's gone from the Marketplace; people already taking it keep it.");
        return m;
    }

    // ---- Admin: review

    @Transactional(readOnly = true)
    public List<Map<String, Object>> adminCourses(String status) {
        admin();
        return courses.findAllByOrderByIdDesc().stream()
                .filter(c -> status == null || status.isBlank() || c.getStatus().name().equalsIgnoreCase(status))
                .map(c -> {
                    Map<String, Object> m = card(c, null);
                    m.put("reviewNote", c.getReviewNote());
                    m.put("createdByName", c.getCreatedByName());
                    m.put("learners", enrolments.findByCourseId(c.getId()).size());
                    return m;
                }).toList();
    }

    @Transactional
    public Map<String, Object> review(Long id, boolean publish, String note) {
        UserPrincipal p = admin();
        Course c = course(id);
        if (publish) {
            if (c.getAccess() == Course.Access.PAID) requirePayouts(c);
            publishNow(c, p);
        } else {
            String n = need(note, 1000, "Say what to change, so the educator can fix it");
            c.setStatus(Course.Status.SENT_BACK);
            c.setReviewNote(n);
            courses.save(c);
            log("MARKET_COURSE_SENT_BACK", "Sent back \"" + c.getTitle() + "\"", "Course", c.getId(), c.getTitle(), p);
        }
        if (c.getEducatorId() != null) {
            educators.findById(c.getEducatorId()).ifPresent(e -> notifier.inbox(e.getUserId(), "MARKET",
                    publish ? "Your course is live" : "Course sent back",
                    publish ? "\"" + c.getTitle() + "\" is in the Marketplace now." : "\"" + c.getTitle() + "\": " + c.getReviewNote(), "market"));
        }
        Map<String, Object> m = card(c, null);
        m.put("message", publish ? "Published" : "Sent back to the educator");
        return m;
    }

    // ================================================================== services (offers) and requests

    public record OfferInput(String title, String description, EducatorOffer.Kind kind, EducatorOffer.Where whereHeld, String city,
                             Double price, String priceNote, String duration, Boolean active) {}

    Map<String, Object> offerJson(EducatorOffer o, Educator e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", o.getId());
        m.put("title", o.getTitle());
        m.put("description", o.getDescription());
        m.put("kind", o.getKind());
        m.put("kindLabel", switch (o.getKind()) {
            case LIVE_CLASS -> "Live class";
            case COACHING -> "One-to-one coaching";
            case WORKSHOP -> "Workshop";
            case OTHER -> "Other";
        });
        m.put("whereHeld", o.getWhereHeld());
        m.put("whereLabel", o.getWhereHeld() == null ? null : switch (o.getWhereHeld()) {
            case ONLINE -> "Online";
            case IN_PERSON -> o.getCity() == null ? "In person" : "In person, " + o.getCity();
            case BOTH -> o.getCity() == null ? "Online or in person" : "Online or in person (" + o.getCity() + ")";
        });
        m.put("city", o.getCity());
        m.put("price", o.getPrice());
        m.put("priceNote", o.getPriceNote());
        m.put("priceLabel", o.getPrice() == null ? "Ask for a price"
                : String.format(Locale.US, "$%.2f", o.getPrice()) + (o.getPriceNote() == null ? "" : " " + o.getPriceNote()));
        m.put("duration", o.getDuration());
        m.put("active", Boolean.TRUE.equals(o.getActive()));
        if (e != null) m.put("educator", educatorBrief(e));
        return m;
    }

    Educator myApprovedEducator(UserPrincipal p) {
        Educator e = rules.educatorOf(p.getUserId());
        if (e == null || e.getStatus() != Educator.Status.APPROVED) throw new AccessDeniedException("Only approved educators can list services");
        return e;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> myOffers() {
        UserPrincipal p = access.current();
        Educator e = rules.educatorOf(p.getUserId());
        if (e == null) return List.of();
        return offers.findByEducatorIdOrderByIdDesc(e.getId()).stream().map(o -> offerJson(o, null)).toList();
    }

    @Transactional
    public Map<String, Object> saveOffer(Long id, OfferInput in) {
        UserPrincipal p = access.current();
        Educator e = myApprovedEducator(p);
        EducatorOffer o = id == null ? EducatorOffer.builder().educatorId(e.getId()).active(true).build()
                : offers.findById(id).filter(x -> Objects.equals(x.getEducatorId(), e.getId()))
                .orElseThrow(() -> new IllegalArgumentException("Service not found"));
        o.setTitle(need(in.title(), 150, "Give the service a title"));
        o.setDescription(clip(in.description(), 2000));
        o.setKind(in.kind() == null ? EducatorOffer.Kind.OTHER : in.kind());
        o.setWhereHeld(in.whereHeld() == null ? EducatorOffer.Where.ONLINE : in.whereHeld());
        o.setCity(clip(in.city(), 120));
        if (in.price() != null && (in.price() < 0 || in.price() > 100000)) throw new IllegalArgumentException("Check the price");
        o.setPrice(in.price());
        o.setPriceNote(clip(in.priceNote(), 60));
        o.setDuration(clip(in.duration(), 60));
        if (in.active() != null) o.setActive(in.active());
        o = offers.save(o);
        return offerJson(o, null);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> browseOffers(String q, EducatorOffer.Kind kind) {
        viewer();
        String s = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        Map<Long, Educator> approved = educators.findByStatusOrderByDisplayNameAsc(Educator.Status.APPROVED).stream()
                .collect(Collectors.toMap(Educator::getId, x -> x));
        return offers.findByActiveTrueOrderByIdDesc().stream()
                .filter(o -> approved.containsKey(o.getEducatorId()))
                .filter(o -> kind == null || o.getKind() == kind)
                .filter(o -> s.isEmpty() || (o.getTitle() + " " + Objects.toString(o.getDescription(), "") + " "
                        + approved.get(o.getEducatorId()).getDisplayName() + " " + Objects.toString(o.getCity(), "")).toLowerCase(Locale.ROOT).contains(s))
                .map(o -> offerJson(o, approved.get(o.getEducatorId()))).toList();
    }

    public record AskInput(String message, String contact, String preferredDate) {}

    @Transactional
    public Map<String, Object> ask(Long offerId, AskInput in) {
        UserPrincipal p = viewer();
        EducatorOffer o = offers.findById(offerId == null ? -1 : offerId).filter(x -> Boolean.TRUE.equals(x.getActive()))
                .orElseThrow(() -> new IllegalArgumentException("That service isn't available"));
        Educator e = educators.findById(o.getEducatorId()).filter(x -> x.getStatus() == Educator.Status.APPROVED)
                .orElseThrow(() -> new IllegalArgumentException("That service isn't available"));
        if (Objects.equals(e.getUserId(), p.getUserId())) throw new IllegalArgumentException("This is your own service");
        String contact = clip(in.contact(), 160);
        if (contact == null) contact = users.findById(p.getUserId()).map(User::getEmail).orElse(null);
        OfferRequest r = requests.save(OfferRequest.builder().offerId(o.getId()).educatorId(e.getId()).fromUserId(p.getUserId())
                .fromName(p.getFullName()).fromBusiness(salonName(p.getSalonId()))
                .message(need(in.message(), 2000, "Write what you'd like to ask")).contact(contact)
                .preferredDate(clip(in.preferredDate(), 60)).status(OfferRequest.Status.NEW).build());
        notifier.inbox(e.getUserId(), "MARKET", "New request: " + o.getTitle(),
                p.getFullName() + (r.getFromBusiness() == null ? "" : " (" + r.getFromBusiness() + ")") + " asked about \"" + o.getTitle() + "\".", "market");
        return Map.of("id", r.getId(), "message", "Sent to " + e.getDisplayName() + ". Their reply will show under Marketplace → My requests.");
    }

    Map<String, Object> requestJson(OfferRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("offerId", r.getOfferId());
        m.put("offerTitle", offers.findById(r.getOfferId()).map(EducatorOffer::getTitle).orElse("Service"));
        m.put("educatorName", educators.findById(r.getEducatorId()).map(Educator::getDisplayName).orElse(null));
        m.put("fromName", r.getFromName());
        m.put("fromBusiness", r.getFromBusiness());
        m.put("message", r.getMessage());
        m.put("contact", r.getContact());
        m.put("preferredDate", r.getPreferredDate());
        m.put("status", r.getStatus());
        m.put("reply", r.getReply());
        m.put("createdAt", r.getCreatedAt());
        m.put("answeredAt", r.getAnsweredAt());
        return m;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> incomingRequests() {
        UserPrincipal p = access.current();
        Educator e = rules.educatorOf(p.getUserId());
        if (e == null) return List.of();
        return requests.findByEducatorIdOrderByIdDesc(e.getId()).stream().map(this::requestJson).toList();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> myRequests() {
        UserPrincipal p = access.current();
        return requests.findByFromUserIdOrderByIdDesc(p.getUserId()).stream().map(this::requestJson).toList();
    }

    public record ReplyInput(String reply, Boolean close) {}

    @Transactional
    public Map<String, Object> reply(Long id, ReplyInput in) {
        UserPrincipal p = access.current();
        Educator e = rules.educatorOf(p.getUserId());
        OfferRequest r = requests.findById(id == null ? -1 : id).filter(x -> e != null && Objects.equals(x.getEducatorId(), e.getId()))
                .orElseThrow(() -> new IllegalArgumentException("Request not found"));
        if (Boolean.TRUE.equals(in.close()) && clip(in.reply(), 2000) == null) {
            r.setStatus(OfferRequest.Status.CLOSED);
        } else {
            r.setReply(need(in.reply(), 2000, "Write your reply"));
            r.setStatus(OfferRequest.Status.ANSWERED);
            r.setAnsweredAt(LocalDateTime.now());
            notifier.inbox(r.getFromUserId(), "MARKET", e.getDisplayName() + " replied",
                    "About \"" + offers.findById(r.getOfferId()).map(EducatorOffer::getTitle).orElse("your request") + "\": " + clip(r.getReply(), 140), "market");
        }
        requests.save(r);
        Map<String, Object> m = requestJson(r);
        m.put("message", r.getStatus() == OfferRequest.Status.CLOSED ? "Closed" : "Reply sent");
        return m;
    }

    // ================================================================== Admin overview and settings

    @Transactional(readOnly = true)
    public Map<String, Object> adminSettings() {
        admin();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("platformFeePercent", feePercentFor(null));
        m.put("categories", categoryTree(true));
        return m;
    }

    public record SettingsInput(Integer platformFeePercent) {}

    @Transactional
    public Map<String, Object> saveSettings(SettingsInput in) {
        UserPrincipal p = admin();
        if (in.platformFeePercent() == null || in.platformFeePercent() < 0 || in.platformFeePercent() > 90) {
            throw new IllegalArgumentException("The fee must be between 0% and 90%");
        }
        MarketSettings s = settings();
        s.setPlatformFeePercent(in.platformFeePercent());
        settingsRepo.save(s);
        log("MARKET_SETTINGS", "Platform fee " + in.platformFeePercent() + "%", "MarketSettings", 1L, "Marketplace", p);
        return adminSettings();
    }

    /** Admin "Give access": a course for one person (by email) or a whole school or salon, without payment. */
    public record GiveInput(Long courseId, String email, Long salonId, String note) {}
}
