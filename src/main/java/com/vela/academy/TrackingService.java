package com.vela.academy;

import com.vela.entity.ConsultationRecord;
import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.repository.ConsultationRecordRepository;
import com.vela.repository.UserRepository;
import com.vela.roles.CustomRole;
import com.vela.roles.Permission;
import com.vela.roles.PermissionResolver;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Tracking for schools:
 * <ul>
 *   <li><b>Assignment tracker</b>: per student, what was assigned, completed, sent, graded and overdue.</li>
 *   <li><b>Practical services</b>: services a student did (mannequin, mock or real client), counted toward
 *       the school's goals, with a skill grade per service kept apart from the counts.</li>
 *   <li><b>School Director dashboard</b>: progress, service totals, work waiting and instructor activity.</li>
 * </ul>
 * Seeing the tracker needs lessons, grading or analytics permission. Adding, correcting and confirming
 * entries and skill grades needs "Grade practice work". The dashboard needs analytics. A student sees
 * only their own services and can add entries that wait for an instructor.
 */
@Service
@RequiredArgsConstructor
public class TrackingService {

    static final int MAX_QUANTITY = 50;
    static final List<String> SKILL_LEVELS = List.of("", "Beginning", "Developing", "Competent", "Mastered");

    private final LessonRepository lessons;
    private final com.vela.school.StudentScope scope;
    private final LessonAssignmentRepository assignments;
    private final PracticeSubmissionRepository practice;
    private final ServiceLogRepository logs;
    private final SkillGradeRepository skills;
    private final PracticeActivityRepository activityRepo;
    private final StudentClassRepository classes;
    private final StudentClassMemberRepository members;
    private final UserRepository users;
    private final AccessRules access;
    private final ServiceCounter counter;
    private final ConsultationRecordRepository consultations;
    private final PermissionResolver permissions;
    private final com.vela.placement.PlacementService placements;
    private final org.springframework.beans.factory.ObjectProvider<com.vela.school.EnrolmentService> enrolments;

    // ------------------------------------------------------------------ access

    private UserPrincipal staffViewer() {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p) || AccessRules.can(p, Permission.PRACTICE_GRADE)
                || AccessRules.can(p, Permission.LESSONS_MANAGE) || AccessRules.can(p, Permission.ANALYTICS_VIEW)) return p;
        throw new AccessDeniedException("Your role doesn't allow viewing student progress");
    }

    private UserPrincipal recorder() {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p) || AccessRules.can(p, Permission.PRACTICE_GRADE)) return p;
        throw new AccessDeniedException("Your role doesn't allow recording or correcting student services");
    }

    private UserPrincipal director() {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p) || AccessRules.can(p, Permission.ANALYTICS_VIEW)) return p;
        throw new AccessDeniedException("Only the School Director (or the salon manager) can open the school dashboard");
    }

    private static Long salonOf(UserPrincipal p, Long salonId) {
        Long salon = AccessRules.isAdmin(p) && salonId != null ? salonId : p.getSalonId();
        if (salon == null) throw new IllegalArgumentException("Pick a school first");
        return salon;
    }

    /** A student of the viewer's school (admins: any school). */
    private User studentFor(UserPrincipal p, Long studentId) {
        User u = users.findById(studentId == null ? -1L : studentId)
                .orElseThrow(() -> new IllegalArgumentException("Student not found"));
        if (!u.hasRole(Role.ROLE_STUDENT)) throw new IllegalArgumentException(u.getFullName() + " is not a student");
        if (!AccessRules.isAdmin(p) && !Objects.equals(p.getSalonId(), salonOf(u))) {
            throw new AccessDeniedException("This student belongs to another school");
        }
        scope.check(p, salonOf(u), u.getUserId());
        return u;
    }

    private static Long salonOf(User u) {
        return u.getSalon() != null ? u.getSalon().getSalonId() : null;
    }

    private static boolean sameSalon(UserPrincipal p, Long salonId) {
        return AccessRules.isAdmin(p) || Objects.equals(p.getSalonId(), salonId);
    }

    // ------------------------------------------------------------------ the school's service list and goals

    /** Listed services in order (the practice activity list), with goals by lower-case name. */
    private record ServiceList(List<String> names, Map<String, Integer> goals) {}

    private ServiceList serviceList(Long salon) {
        List<PracticeActivity> rows = salon == null ? List.of() : activityRepo.findBySalonIdOrderBySortOrderAscIdAsc(salon);
        if (rows.isEmpty()) return new ServiceList(AcademyService.DEFAULT_ACTIVITIES, Map.of());
        Map<String, Integer> goals = new HashMap<>();
        for (PracticeActivity a : rows) if (a.getGoal() != null && a.getGoal() > 0) goals.put(key(a.getName()), a.getGoal());
        return new ServiceList(rows.stream().map(PracticeActivity::getName).toList(), goals);
    }

    static String key(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static int qty(ServiceLog l) {
        return l.getQuantity() == null ? 1 : l.getQuantity();
    }

    /** Share of the goals reached (each service capped at its goal), or null when no goals are set. */
    private static Integer goalPercent(Map<String, Integer> goals, Map<String, Integer> confirmedByService) {
        if (goals.isEmpty()) return null;
        long want = 0, have = 0;
        for (var g : goals.entrySet()) {
            want += g.getValue();
            have += Math.min(g.getValue(), confirmedByService.getOrDefault(g.getKey(), 0));
        }
        return want == 0 ? null : (int) Math.round(100.0 * have / want);
    }

    // ------------------------------------------------------------------ assignment status

    private static boolean finished(String status) {
        return "DONE".equals(status) || "SUBMITTED".equals(status) || "GRADED".equals(status);
    }

    /** NOT_STARTED, STARTED, PRACTICE_DUE (lesson done, practice not sent), SUBMITTED, GRADED or DONE. */
    private static String status(LessonAssignment a, List<PracticeSubmission> forIt) {
        boolean graded = forIt.stream().anyMatch(s -> s.getStatus() == PracticeSubmission.Status.GRADED);
        boolean started = a.getWatchedSeconds() != null && a.getWatchedSeconds() > 0;
        boolean lessonDone = a.getCompletedAt() != null;
        if (Boolean.TRUE.equals(a.getRequirePractice())) {
            if (graded) return "GRADED";
            if (!forIt.isEmpty()) return "SUBMITTED";
            if (lessonDone) return "PRACTICE_DUE";
        } else if (lessonDone) {
            return "DONE";
        }
        return started ? "STARTED" : "NOT_STARTED";
    }

    private static boolean overdue(LessonAssignment a, String status, LocalDate today) {
        return !finished(status) && a.getDueDate() != null && a.getDueDate().isBefore(today);
    }

    private static LocalDateTime later(LocalDateTime a, LocalDateTime b) {
        if (b == null) return a;
        return a == null || b.isAfter(a) ? b : a;
    }

    // ------------------------------------------------------------------ tracker

    /** One row per student: assignments, practice, services and goal progress. Optional class filter. */
    @Transactional(readOnly = true)
    public Map<String, Object> tracker(Long salonId, Long classId) {
        UserPrincipal p = staffViewer();
        Long salon = salonOf(p, salonId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", salon);
        m.put("today", counter.today(salon));
        m.put("classes", classes.findBySalonIdOrderByNameAsc(salon).stream()
                .map(c -> Map.<String, Object>of("id", c.getId(), "name", c.getName())).toList());
        m.put("classId", classId);
        m.put("students", scope.filter(p, salon, trackerRows(salon, classId), r -> ((Number) r.get("userId")).longValue()));
        m.put("hasGoals", !serviceList(salon).goals().isEmpty());
        return m;
    }

    private Map<Long, List<String>> classNames(Long salon) {
        Map<Long, String> byId = new HashMap<>();
        for (StudentClass c : classes.findBySalonIdOrderByNameAsc(salon)) byId.put(c.getId(), c.getName());
        Map<Long, List<String>> out = new HashMap<>();
        if (byId.isEmpty()) return out;
        for (StudentClassMember mem : members.findByClassIdIn(byId.keySet())) {
            out.computeIfAbsent(mem.getStudentUserId(), k -> new ArrayList<>()).add(byId.get(mem.getClassId()));
        }
        out.values().forEach(Collections::sort);
        return out;
    }

    private List<Map<String, Object>> trackerRows(Long salon, Long classId) {
        List<User> students = users.findBySalonIdAndRole(salon, Role.ROLE_STUDENT).stream().filter(User::isActive)
                .sorted(Comparator.comparing(u -> Optional.ofNullable(u.getFullName()).orElse(""), String.CASE_INSENSITIVE_ORDER))
                .toList();
        if (classId != null) {
            StudentClass c = classes.findById(classId).orElseThrow(() -> new IllegalArgumentException("Class not found"));
            if (!Objects.equals(c.getSalonId(), salon)) throw new AccessDeniedException("This class belongs to another school");
            Set<Long> in = members.findByClassId(classId).stream().map(StudentClassMember::getStudentUserId).collect(Collectors.toSet());
            students = students.stream().filter(u -> in.contains(u.getUserId())).toList();
        }
        List<Long> ids = students.stream().map(User::getUserId).toList();
        if (ids.isEmpty()) return List.of();
        Map<Long, List<LessonAssignment>> asg = assignments.findByStudentUserIdIn(ids).stream()
                .collect(Collectors.groupingBy(LessonAssignment::getStudentUserId));
        List<PracticeSubmission> subs = practice.findByStudentUserIdIn(ids);
        Map<Long, List<PracticeSubmission>> subsByStudent = subs.stream()
                .collect(Collectors.groupingBy(PracticeSubmission::getStudentUserId));
        Map<Long, List<PracticeSubmission>> subsByAssignment = subs.stream().filter(s -> s.getAssignmentId() != null)
                .collect(Collectors.groupingBy(PracticeSubmission::getAssignmentId));
        Map<Long, List<ServiceLog>> svc = logs.findByStudentUserIdIn(ids).stream()
                .collect(Collectors.groupingBy(ServiceLog::getStudentUserId));
        Map<Long, List<String>> names = classNames(salon);
        ServiceList list = serviceList(salon);
        LocalDate today = counter.today(salon);

        List<Map<String, Object>> rows = new ArrayList<>();
        for (User u : students) {
            List<LessonAssignment> mine = asg.getOrDefault(u.getUserId(), List.of());
            int done = 0, late = 0;
            for (LessonAssignment a : mine) {
                String st = status(a, subsByAssignment.getOrDefault(a.getId(), List.of()));
                if (finished(st)) done++;
                if (overdue(a, st, today)) late++;
            }
            List<PracticeSubmission> mySubs = subsByStudent.getOrDefault(u.getUserId(), List.of());
            List<PracticeSubmission> graded = mySubs.stream().filter(s -> s.getStatus() == PracticeSubmission.Status.GRADED).toList();
            List<ServiceLog> myLogs = svc.getOrDefault(u.getUserId(), List.of());
            Map<String, Integer> confirmed = new HashMap<>();
            int total = 0, pending = 0;
            for (ServiceLog l : myLogs) {
                if (l.getStatus() == ServiceLog.Status.CONFIRMED) {
                    confirmed.merge(key(l.getService()), qty(l), Integer::sum);
                    total += qty(l);
                } else {
                    pending += qty(l);
                }
            }
            LocalDateTime last = null;
            for (LessonAssignment a : mine) last = later(last, a.getCompletedAt());
            for (PracticeSubmission s : mySubs) last = later(last, s.getCreatedAt());
            for (ServiceLog l : myLogs) last = later(last, l.getCreatedAt());

            Map<String, Object> r = new LinkedHashMap<>();
            r.put("userId", u.getUserId());
            r.put("fullName", u.getFullName());
            r.put("email", u.getEmail());
            r.put("classes", names.getOrDefault(u.getUserId(), List.of()));
            r.put("assigned", mine.size());
            r.put("completed", done);
            r.put("submitted", mySubs.size());
            r.put("graded", graded.size());
            r.put("waiting", mySubs.size() - graded.size());
            r.put("overdue", late);
            r.put("averageGrade", graded.isEmpty() ? null
                    : Math.round(10.0 * graded.stream().mapToInt(s -> s.getGrade() == null ? 0 : s.getGrade()).average().orElse(0)) / 10.0);
            r.put("services", total);
            r.put("servicesPending", pending);
            r.put("goalPercent", goalPercent(list.goals(), confirmed));
            r.put("lastActivity", last);
            rows.add(r);
        }
        return rows;
    }

    /** One student's assignments with their status, and their practical services. */
    @Transactional(readOnly = true)
    public Map<String, Object> studentDetail(Long studentId) {
        UserPrincipal p = staffViewer();
        User u = studentFor(p, studentId);
        Long salon = salonOf(u);
        LocalDate today = counter.today(salon);
        List<LessonAssignment> mine = assignments.findByStudentUserIdOrderByCreatedAtDesc(u.getUserId()).stream()
                .filter(a -> com.vela.school.EnrolmentService.atSalon(a.getSalonId(), salon)).toList();
        Map<Long, List<PracticeSubmission>> subsByAssignment = practice.findByStudentUserIdOrderByCreatedAtDesc(u.getUserId()).stream()
                .filter(s -> s.getAssignmentId() != null && com.vela.school.EnrolmentService.atSalon(s.getSalonId(), salon)).collect(Collectors.groupingBy(PracticeSubmission::getAssignmentId));
        Map<Long, Lesson> lessonById = new HashMap<>();
        for (Lesson l : lessons.findAllById(mine.stream().map(LessonAssignment::getLessonId).collect(Collectors.toSet()))) {
            lessonById.put(l.getId(), l);
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (LessonAssignment a : mine) {
            List<PracticeSubmission> forIt = subsByAssignment.getOrDefault(a.getId(), List.of());
            String st = status(a, forIt);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("lessonId", a.getLessonId());
            Lesson l = lessonById.get(a.getLessonId());
            m.put("lessonTitle", l != null ? l.getTitle() : "Lesson removed");
            m.put("assignedByName", a.getAssignedByName());
            m.put("assignedAt", a.getCreatedAt());
            m.put("dueDate", a.getDueDate());
            m.put("requirePractice", Boolean.TRUE.equals(a.getRequirePractice()));
            m.put("status", st);
            m.put("overdue", overdue(a, st, today));
            forIt.stream().filter(s -> s.getStatus() == PracticeSubmission.Status.GRADED).findFirst()
                    .ifPresent(s -> m.put("grade", s.getGrade()));
            forIt.stream().map(PracticeSubmission::getCreatedAt).filter(Objects::nonNull).max(Comparator.naturalOrder())
                    .ifPresent(t -> m.put("submittedAt", t));
            list.add(m);
        }
        Map<String, Object> student = new LinkedHashMap<>();
        student.put("userId", u.getUserId());
        student.put("fullName", u.getFullName());
        student.put("email", u.getEmail());
        student.put("classes", classNames(salon).getOrDefault(u.getUserId(), List.of()));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("student", student);
        out.put("today", today);
        out.put("assignments", list);
        out.put("services", summary(u, p));
        return out;
    }

    // ------------------------------------------------------------------ practical services

    @Transactional(readOnly = true)
    public Map<String, Object> servicesOf(Long studentId) {
        UserPrincipal p = staffViewer();
        return summary(studentFor(p, studentId), p);
    }

    /** The signed-in student's own services. */
    @Transactional(readOnly = true)
    public Map<String, Object> myServices() {
        UserPrincipal p = access.current();
        User u = users.findById(p.getUserId()).orElseThrow(() -> new IllegalArgumentException("Account not found"));
        if (!u.hasRole(Role.ROLE_STUDENT)) throw new AccessDeniedException("Service tracking is for students");
        return summary(u, p);
    }

    private Map<String, Object> summary(User u, UserPrincipal viewer) {
        Long salon = salonOf(u);
        LocalDate today = counter.today(salon);
        LocalDate week = today.with(DayOfWeek.MONDAY);
        LocalDate month = today.withDayOfMonth(1);
        ServiceList list = serviceList(salon);
        List<ServiceLog> entries = logs.findByStudentUserIdOrderByPerformedOnDescIdDesc(u.getUserId()).stream()
                .filter(l -> com.vela.school.EnrolmentService.atSalon(l.getSalonId(), salon)).toList();
        Map<String, SkillGrade> skillByService = new LinkedHashMap<>();
        for (SkillGrade s : skills.findByStudentUserId(u.getUserId())) {
            if (com.vela.school.EnrolmentService.atSalon(s.getSalonId(), salon)) skillByService.putIfAbsent(key(s.getService()), s);
        }

        Map<String, Map<String, Object>> rows = new LinkedHashMap<>();
        Function<String, Map<String, Object>> row = name -> rows.computeIfAbsent(key(name), k -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("name", name.trim());
            r.put("goal", list.goals().get(k));
            for (String f : List.of("today", "week", "month", "total", "mannequin", "mock", "client", "pending")) r.put(f, 0);
            r.put("listed", false);
            return r;
        });
        for (String n : list.names()) row.apply(n).put("listed", true);
        Map<String, Integer> confirmedByService = new HashMap<>();
        int tToday = 0, tWeek = 0, tMonth = 0, tTotal = 0, tPending = 0;
        for (ServiceLog l : entries) {
            Map<String, Object> r = row.apply(l.getService());
            int q = qty(l);
            if (l.getStatus() != ServiceLog.Status.CONFIRMED) {
                add(r, "pending", q);
                tPending += q;
                continue;
            }
            add(r, "total", q);
            tTotal += q;
            add(r, switch (l.getSetting()) {
                case MANNEQUIN -> "mannequin";
                case MOCK -> "mock";
                case CLIENT -> "client";
            }, q);
            confirmedByService.merge(key(l.getService()), q, Integer::sum);
            LocalDate d = l.getPerformedOn();
            if (d.equals(today)) { add(r, "today", q); tToday += q; }
            if (!d.isBefore(week) && !d.isAfter(today)) { add(r, "week", q); tWeek += q; }
            if (!d.isBefore(month) && !d.isAfter(today)) { add(r, "month", q); tMonth += q; }
        }
        for (SkillGrade s : skillByService.values()) {
            Map<String, Object> sk = new LinkedHashMap<>();
            sk.put("level", s.getLevel());
            sk.put("label", SKILL_LEVELS.get(Math.max(0, Math.min(4, s.getLevel()))));
            sk.put("note", s.getNote());
            sk.put("byName", s.getGradedByName());
            sk.put("at", s.getUpdatedAt());
            row.apply(s.getService()).put("skill", sk);
        }
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("today", tToday);
        totals.put("week", tWeek);
        totals.put("month", tMonth);
        totals.put("total", tTotal);
        totals.put("pending", tPending);

        boolean canRecord = AccessRules.isAdmin(viewer) || (AccessRules.can(viewer, Permission.PRACTICE_GRADE)
                && Objects.equals(viewer.getSalonId(), salon) && !Objects.equals(viewer.getUserId(), u.getUserId()));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentId", u.getUserId());
        m.put("studentName", u.getFullName());
        m.put("today", today);
        m.put("weekStart", week);
        m.put("monthStart", month);
        m.put("services", new ArrayList<>(rows.values()));
        m.put("totals", totals);
        m.put("goalPercent", goalPercent(list.goals(), confirmedByService));
        m.put("entries", entries.stream().limit(200).map(l -> entryJson(l, viewer)).toList());
        m.put("canRecord", canRecord);
        m.put("skillLevels", SKILL_LEVELS.subList(1, SKILL_LEVELS.size()));
        return m;
    }

    private static void add(Map<String, Object> r, String field, int q) {
        r.put(field, (Integer) r.get(field) + q);
    }

    private boolean canChange(ServiceLog l, UserPrincipal p) {
        if (AccessRules.isAdmin(p)) return true;
        if (Objects.equals(l.getStudentUserId(), p.getUserId())) {
            return l.getStatus() == ServiceLog.Status.PENDING && l.getSource() == ServiceLog.Source.MANUAL;
        }
        return AccessRules.can(p, Permission.PRACTICE_GRADE) && Objects.equals(p.getSalonId(), l.getSalonId());
    }

    private Map<String, Object> entryJson(ServiceLog l, UserPrincipal viewer) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", l.getId());
        m.put("studentId", l.getStudentUserId());
        m.put("studentName", l.getStudentName());
        m.put("service", l.getService());
        m.put("setting", l.getSetting());
        m.put("performedOn", l.getPerformedOn());
        m.put("quantity", qty(l));
        m.put("source", l.getSource());
        m.put("status", l.getStatus());
        m.put("note", l.getNote());
        m.put("placementId", l.getPlacementId());
        m.put("placeName", l.getPlaceName());
        m.put("addedByName", l.getAddedByName());
        m.put("confirmedByName", l.getConfirmedByName());
        m.put("createdAt", l.getCreatedAt());
        m.put("canChange", canChange(l, viewer));
        return m;
    }

    public record LogInput(Long studentId, String service, String setting, LocalDate performedOn, Integer quantity, String note, Long placementId) {}

    private void fill(ServiceLog l, LogInput in, LocalDate today) {
        String service = in.service() == null ? "" : in.service().trim().replaceAll("\\s+", " ");
        if (service.isEmpty()) throw new IllegalArgumentException("Pick the service");
        if (service.length() > 80) throw new IllegalArgumentException("Keep the service name under 80 characters");
        ServiceLog.Setting setting;
        try {
            setting = ServiceLog.Setting.valueOf(String.valueOf(in.setting()).trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Pick where it was done: mannequin, mock or real client");
        }
        LocalDate on = in.performedOn() != null ? in.performedOn() : today;
        if (on.isAfter(today)) throw new IllegalArgumentException("The date can't be in the future");
        if (on.isBefore(today.minusYears(5))) throw new IllegalArgumentException("The date is too far in the past");
        int q = in.quantity() == null ? 1 : in.quantity();
        if (q < 1 || q > MAX_QUANTITY) throw new IllegalArgumentException("Count must be 1 to " + MAX_QUANTITY);
        String note = in.note() == null ? null : in.note().trim();
        if (note != null && note.length() > 300) throw new IllegalArgumentException("Keep the note under 300 characters");
        l.setService(service);
        l.setSetting(setting);
        l.setPerformedOn(on);
        l.setQuantity(q);
        l.setNote(note == null || note.isEmpty() ? null : note);
    }

    /** A student logs their own service (waits for an instructor); an instructor logs one for a student (counted at once). */
    @Transactional
    public Map<String, Object> addLog(LogInput in) {
        UserPrincipal p = access.current();
        User student;
        boolean self = AccessRules.isStudentOnly(p);
        if (self) {
            student = users.findById(p.getUserId()).orElseThrow(() -> new IllegalArgumentException("Account not found"));
            if (in.studentId() != null && !in.studentId().equals(p.getUserId())) {
                throw new AccessDeniedException("You can only add your own services");
            }
        } else {
            recorder();
            student = studentFor(p, in.studentId());
            if (Objects.equals(student.getUserId(), p.getUserId())) throw new AccessDeniedException("You can't record your own services");
        }
        ServiceLog l = new ServiceLog();
        fill(l, in, counter.today(salonOf(student)));
        l.setSalonId(salonOf(student));
        l.setStudentUserId(student.getUserId());
        l.setStudentName(student.getFullName());
        l.setSource(ServiceLog.Source.MANUAL);
        l.setAddedByUserId(p.getUserId());
        l.setAddedByName(p.getFullName());
        if (self && in.placementId() != null) {
            // done at a partner salon: counts toward the school, and the salon confirms it
            com.vela.placement.Placement pl = placements.studentPlacement(student.getUserId(), in.placementId(), l.getPerformedOn(), false);
            if (!java.util.Objects.equals(pl.getSchoolId(), l.getSalonId())) throw new IllegalArgumentException("This placement is from another school");
            l.setPlacementId(pl.getId());
            l.setPlaceName(placements.salonName(pl));
        }
        if (self) {
            l.setStatus(ServiceLog.Status.PENDING);
        } else {
            l.setStatus(ServiceLog.Status.CONFIRMED);
            l.setConfirmedByUserId(p.getUserId());
            l.setConfirmedByName(p.getFullName());
            l.setConfirmedAt(LocalDateTime.now());
        }
        return entryJson(logs.save(l), p);
    }

    private ServiceLog changeable(Long id, UserPrincipal p) {
        ServiceLog l = logs.findById(id).orElseThrow(() -> new IllegalArgumentException("Entry not found"));
        if (!canChange(l, p)) {
            throw new AccessDeniedException(Objects.equals(l.getStudentUserId(), p.getUserId())
                    ? "An instructor already confirmed this entry; ask them to correct it"
                    : "You can't change this entry");
        }
        return l;
    }

    @Transactional
    public Map<String, Object> updateLog(Long id, LogInput in) {
        UserPrincipal p = access.current();
        ServiceLog l = changeable(id, p);
        fill(l, in, counter.today(l.getSalonId()));
        return entryJson(logs.save(l), p);
    }

    @Transactional
    public void deleteLog(Long id) {
        UserPrincipal p = access.current();
        logs.delete(changeable(id, p));
    }

    @Transactional
    public Map<String, Object> confirmLog(Long id) {
        UserPrincipal p = recorder();
        ServiceLog l = logs.findById(id).orElseThrow(() -> new IllegalArgumentException("Entry not found"));
        if (!sameSalon(p, l.getSalonId())) throw new AccessDeniedException("This entry belongs to another school");
        if (Objects.equals(l.getStudentUserId(), p.getUserId())) throw new AccessDeniedException("You can't confirm your own services");
        if (l.getPlacementId() != null && l.getStatus() != ServiceLog.Status.CONFIRMED) {
            throw new IllegalArgumentException(l.getPlaceName() + " confirms the services done there");
        }
        if (l.getStatus() != ServiceLog.Status.CONFIRMED) {
            l.setStatus(ServiceLog.Status.CONFIRMED);
            l.setConfirmedByUserId(p.getUserId());
            l.setConfirmedByName(p.getFullName());
            l.setConfirmedAt(LocalDateTime.now());
        }
        return entryJson(logs.save(l), p);
    }

    /** Students' own entries waiting for an instructor, oldest first. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> pending(Long salonId) {
        UserPrincipal p = staffViewer();
        List<ServiceLog> list = AccessRules.isAdmin(p) && salonId == null
                ? logs.findByStatusOrderByCreatedAtAsc(ServiceLog.Status.PENDING)
                : scope.filter(p, salonOf(p, salonId), logs.findBySalonIdAndStatusOrderByCreatedAtAsc(salonOf(p, salonId), ServiceLog.Status.PENDING),
                        ServiceLog::getStudentUserId);
        // services at a partner salon are confirmed by the salon, not here
        return list.stream().filter(l -> l.getPlacementId() == null).map(l -> entryJson(l, p)).toList();
    }

    public record SkillInput(Long studentId, String service, Integer level, String note) {}

    /** Sets (level 1-4) or clears (level 0) a student's skill grade for one service. Returns the student's services. */
    @Transactional
    public Map<String, Object> setSkill(SkillInput in) {
        UserPrincipal p = recorder();
        User u = studentFor(p, in.studentId());
        if (Objects.equals(u.getUserId(), p.getUserId())) throw new AccessDeniedException("You can't grade your own skills");
        String service = in.service() == null ? "" : in.service().trim().replaceAll("\\s+", " ");
        if (service.isEmpty() || service.length() > 80) throw new IllegalArgumentException("Pick the service");
        int level = in.level() == null ? 0 : in.level();
        if (level < 0 || level > 4) throw new IllegalArgumentException("Skill level must be 1 to 4 (0 clears it)");
        String note = in.note() == null || in.note().isBlank() ? null : in.note().trim();
        if (note != null && note.length() > 300) throw new IllegalArgumentException("Keep the note under 300 characters");
        Optional<SkillGrade> existing = skills.findByStudentUserId(u.getUserId()).stream()
                .filter(s -> com.vela.school.EnrolmentService.atSalon(s.getSalonId(), salonOf(u)) && key(s.getService()).equals(key(service))).findFirst();
        if (level == 0) {
            existing.ifPresent(skills::delete);
        } else {
            SkillGrade s = existing.orElseGet(() -> SkillGrade.builder().studentUserId(u.getUserId()).salonId(salonOf(u)).build());
            s.setService(service);
            s.setLevel(level);
            s.setNote(note);
            s.setGradedByUserId(p.getUserId());
            s.setGradedByName(p.getFullName());
            s.setUpdatedAt(LocalDateTime.now());
            skills.save(s);
        }
        skills.flush();
        return summary(u, p);
    }

    // ------------------------------------------------------------------ School Director dashboard

    @Transactional(readOnly = true)
    public Map<String, Object> schoolDashboard(Long salonId) {
        UserPrincipal p = director();
        Long salon = salonOf(p, salonId);
        LocalDate today = counter.today(salon);
        LocalDate week = today.with(DayOfWeek.MONDAY);
        LocalDate month = today.withDayOfMonth(1);
        LocalDateTime since = LocalDateTime.now().minusDays(30);
        List<Map<String, Object>> rows = trackerRows(salon, null);
        Set<Long> studentIds = rows.stream().map(r -> (Long) r.get("userId")).collect(Collectors.toSet());
        ServiceList list = serviceList(salon);

        Map<String, Object> work = new LinkedHashMap<>();
        work.put("students", rows.size());
        work.put("classes", classes.countBySalonId(salon));
        work.put("assigned", sum(rows, "assigned"));
        work.put("completed", sum(rows, "completed"));
        work.put("overdue", sum(rows, "overdue"));
        work.put("practiceToGrade", practice.findBySalonIdAndStatusOrderByCreatedAtAsc(salon, PracticeSubmission.Status.SUBMITTED).size());
        work.put("approvalsWaiting", consultations.findBySupervisionStatusAndSalonIdOrderBySupervisionRequestedAtAsc("REQUESTED", salon).size());
        work.put("servicesToConfirm", logs.findBySalonIdAndStatusOrderByCreatedAtAsc(salon, ServiceLog.Status.PENDING).size());
        List<Integer> pcts = rows.stream().map(r -> (Integer) r.get("goalPercent")).filter(Objects::nonNull).toList();
        work.put("averageGoalPercent", pcts.isEmpty() ? null : (int) Math.round(pcts.stream().mapToInt(i -> i).average().orElse(0)));

        List<ServiceLog> all = studentIds.isEmpty() ? List.of() : logs.findByStudentUserIdIn(studentIds);
        int sToday = 0, sWeek = 0, sMonth = 0, sTotal = 0, sClient = 0;
        Map<String, Integer> byService = new HashMap<>();
        Map<String, Map<Long, Integer>> byServiceStudent = new HashMap<>();
        for (ServiceLog l : all) {
            if (l.getStatus() != ServiceLog.Status.CONFIRMED) continue;
            int q = qty(l);
            sTotal += q;
            if (l.getSetting() == ServiceLog.Setting.CLIENT) sClient += q;
            LocalDate d = l.getPerformedOn();
            if (d.equals(today)) sToday += q;
            if (!d.isBefore(week) && !d.isAfter(today)) sWeek += q;
            if (!d.isBefore(month) && !d.isAfter(today)) sMonth += q;
            byService.merge(key(l.getService()), q, Integer::sum);
            byServiceStudent.computeIfAbsent(key(l.getService()), k -> new HashMap<>()).merge(l.getStudentUserId(), q, Integer::sum);
        }
        Map<String, Object> services = new LinkedHashMap<>();
        services.put("today", sToday);
        services.put("week", sWeek);
        services.put("month", sMonth);
        services.put("total", sTotal);
        services.put("realClient", sClient);
        List<Map<String, Object>> perService = new ArrayList<>();
        for (String n : list.names()) {
            Integer goal = list.goals().get(key(n));
            Map<Long, Integer> per = byServiceStudent.getOrDefault(key(n), Map.of());
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("name", n);
            r.put("goal", goal);
            r.put("total", byService.getOrDefault(key(n), 0));
            r.put("studentsAtGoal", goal == null ? null : per.values().stream().filter(v -> v >= goal).count());
            perService.add(r);
        }
        services.put("byService", perService);

        // Students who need attention: overdue work first, then lowest goal progress (under 25%).
        List<Map<String, Object>> attention = rows.stream()
                .filter(r -> (Integer) r.get("overdue") > 0 || (r.get("goalPercent") != null && (Integer) r.get("goalPercent") < 25))
                .sorted(Comparator.<Map<String, Object>>comparingInt(r -> -(Integer) r.get("overdue"))
                        .thenComparingInt(r -> r.get("goalPercent") == null ? 101 : (Integer) r.get("goalPercent")))
                .limit(10)
                .map(r -> {
                    Map<String, Object> a = new LinkedHashMap<>();
                    a.put("userId", r.get("userId"));
                    a.put("fullName", r.get("fullName"));
                    a.put("classes", r.get("classes"));
                    a.put("overdue", r.get("overdue"));
                    a.put("goalPercent", r.get("goalPercent"));
                    return a;
                }).toList();

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", salon);
        m.put("today", today);
        m.put("work", work);
        m.put("services", services);
        m.put("attention", attention);
        m.put("enrolment", enrolments.getObject().tiles(salon));
        m.put("students", rows);
        m.put("instructors", instructorActivity(salon, since, all));
        m.put("activityDays", 30);
        return m;
    }

    private static int sum(List<Map<String, Object>> rows, String field) {
        return rows.stream().mapToInt(r -> (Integer) r.get(field)).sum();
    }

    /** What each staff member did for students in the last 30 days. */
    private List<Map<String, Object>> instructorActivity(Long salon, LocalDateTime since, List<ServiceLog> logsOfStudents) {
        Map<Long, User> staff = new LinkedHashMap<>();
        for (User u : users.findBySalonIdAndRole(salon, Role.ROLE_STYLIST)) staff.put(u.getUserId(), u);
        for (User u : users.findBySalonIdAndRole(salon, Role.ROLE_MANAGER)) staff.putIfAbsent(u.getUserId(), u);
        List<Lesson> recentLessons = lessons.findBySalonIdOrSalonIdIsNullOrderByCreatedAtDesc(salon).stream()
                .filter(l -> l.getCreatedAt() != null && !l.getCreatedAt().isBefore(since)).toList();
        List<LessonAssignment> recentAssign = assignments.findBySalonId(salon).stream()
                .filter(a -> a.getCreatedAt() != null && !a.getCreatedAt().isBefore(since)).toList();
        List<PracticeSubmission> recentGrades = practice.findBySalonId(salon).stream()
                .filter(s -> s.getGradedAt() != null && !s.getGradedAt().isBefore(since)).toList();
        List<ConsultationRecord> decided = consultations.findBySalonIdAndSupervisionDecidedAtGreaterThanEqual(salon, since);
        List<ServiceLog> recorded = logsOfStudents.stream()
                .filter(l -> l.getSource() == ServiceLog.Source.MANUAL && l.getConfirmedAt() != null && !l.getConfirmedAt().isBefore(since))
                .toList();

        List<Map<String, Object>> out = new ArrayList<>();
        for (User u : staff.values()) {
            if (!u.isActive()) continue;
            Long id = u.getUserId();
            long lessonsMade = 0, assigned = 0, graded = 0, approvals = 0, services = 0;
            LocalDateTime last = null;
            for (Lesson l : recentLessons) if (id.equals(l.getCreatedByUserId())) { lessonsMade++; last = later(last, l.getCreatedAt()); }
            for (LessonAssignment a : recentAssign) if (id.equals(a.getAssignedByUserId())) { assigned++; last = later(last, a.getCreatedAt()); }
            for (PracticeSubmission s : recentGrades) if (id.equals(s.getGradedByUserId())) { graded++; last = later(last, s.getGradedAt()); }
            for (ConsultationRecord c : decided) if (id.equals(c.getSupervisorUserId())) { approvals++; last = later(last, c.getSupervisionDecidedAt()); }
            for (ServiceLog l : recorded) if (id.equals(l.getConfirmedByUserId())) { services++; last = later(last, l.getConfirmedAt()); }
            Map<Role, CustomRole> custom = permissions.customRolesOf(u);
            String role = custom.values().stream().map(CustomRole::getName).filter(Objects::nonNull).findFirst()
                    .orElse(u.hasRole(Role.ROLE_MANAGER) ? "Manager" : "Stylist");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", id);
            m.put("fullName", u.getFullName());
            m.put("role", role);
            m.put("lessonsCreated", lessonsMade);
            m.put("assigned", assigned);
            m.put("graded", graded);
            m.put("approvals", approvals);
            m.put("servicesRecorded", services);
            m.put("total", lessonsMade + assigned + graded + approvals + services);
            m.put("lastActive", last);
            out.add(m);
        }
        out.sort(Comparator.<Map<String, Object>>comparingLong(m -> -(Long) m.get("total"))
                .thenComparing(m -> String.valueOf(m.get("fullName")), String.CASE_INSENSITIVE_ORDER));
        return out;
    }
}
