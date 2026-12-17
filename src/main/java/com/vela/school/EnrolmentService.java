package com.vela.school;

import com.vela.academy.ServiceCounter;
import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.leave.StudentMentor;
import com.vela.leave.StudentMentorRepository;
import com.vela.notify.Notifier;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Where each student is in their school: active, on hold, completed (or graduated) or withdrawn.
 * <p>
 * Nothing about a student is deleted. Finishing or leaving changes the status, keeps every hour, grade and record,
 * and lists the student under Past students; it can always be undone with Restore. Every change is kept in
 * {@link EnrolmentEvent} with who made it, when and why.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EnrolmentService {

    static final String DEFAULT_PROGRAMME_WORD = "Programme";
    static final String DEFAULT_FINISH_WORD = "Completed";
    static final List<String> FINISH_WORDS = List.of("Completed", "Graduated");
    private static final String SYSTEM = "Vela Muse";

    private final UserRepository users;
    private final StudentScope scope;
    private final StudentProgressRepository progressRepo;
    private final EnrolmentEventRepository events;
    private final SchoolSettingsRepository settingsRepo;
    private final AttendanceEntryRepository entries;
    private final StudentMentorRepository mentors;
    private final com.vela.academy.StudentClassRepository classRepo;
    private final com.vela.academy.StudentClassMemberRepository classMembers;
    private final AccessRules access;
    private final ServiceCounter counter;
    private final Notifier notifier;
    private final SchoolService school;

    // ------------------------------------------------------------------ reading

    /** A student's status. Rows from before statuses read as ACTIVE, or WITHDRAWN when the account is off. */
    public static EnrolmentStatus statusOf(User u, StudentProgress sp) {
        if (sp != null && sp.getStatus() != null) return sp.getStatus();
        return u.isActive() ? EnrolmentStatus.ACTIVE : EnrolmentStatus.WITHDRAWN;
    }

    public EnrolmentStatus statusOf(User u) {
        return statusOf(u, progressRepo.findById(u.getUserId()).orElse(null));
    }

    static String programmeWord(SchoolSettings s) {
        return s == null || s.getProgrammeWord() == null || s.getProgrammeWord().isBlank() ? DEFAULT_PROGRAMME_WORD : s.getProgrammeWord();
    }

    static String finishWord(SchoolSettings s) {
        return s == null || s.getFinishWord() == null || s.getFinishWord().isBlank() ? DEFAULT_FINISH_WORD : s.getFinishWord();
    }

    /** What the school shows for a status, using its own word for finishing. */
    static String label(EnrolmentStatus st, SchoolSettings s) {
        return switch (st) {
            case WAITING -> "Waiting approval";
            case ACTIVE -> "Active";
            case ON_HOLD -> "On hold";
            case COMPLETED -> finishWord(s);
            case WITHDRAWN -> "Withdrawn";
        };
    }

    /** The enrolment part of a student's page. */
    static Map<String, Object> block(User u, StudentProgress sp, SchoolSettings s) {
        EnrolmentStatus st = statusOf(u, sp);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", st.name());
        m.put("label", label(st, s));
        m.put("past", st.past());
        m.put("programme", sp == null ? null : sp.getProgramme());
        m.put("startDate", sp == null ? null : sp.getStartDate());
        m.put("finishedOn", sp == null ? null : sp.getFinishedOn());
        m.put("statusSince", sp == null ? null : sp.getStatusSince());
        m.put("statusReason", sp == null ? null : sp.getStatusReason());
        m.put("statusByName", sp == null ? null : sp.getStatusByName());
        m.put("programmeWord", programmeWord(s));
        m.put("finishWord", finishWord(s));
        return m;
    }

    private SchoolSettings settings(Long salon) {
        return salon == null ? SchoolService.defaults(null) : settingsRepo.findById(salon).orElseGet(() -> SchoolService.defaults(salon));
    }

    private static Long salonOf(User u) {
        return u.getSalon() != null ? u.getSalon().getSalonId() : null;
    }

    /** Accounts their owners deleted stay only as anonymous placeholders; they are not listed. */
    private static boolean placeholder(User u) {
        return u.getEmail() != null && u.getEmail().endsWith("@deleted.invalid") || "DELETED".equals(u.getAuthProvider());
    }

    private UserPrincipal viewer() {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p) || AccessRules.can(p, Permission.TEAM_MANAGE) || AccessRules.can(p, Permission.STUDENTS_MANAGE)
                || AccessRules.can(p, Permission.ATTENDANCE_CONFIRM)
                || AccessRules.can(p, Permission.PRACTICE_GRADE) || AccessRules.can(p, Permission.ANALYTICS_VIEW)) return p;
        throw new AccessDeniedException("Your role doesn't allow viewing the school's students");
    }

    private static boolean canChange(UserPrincipal p) {
        return AccessRules.isAdmin(p) || AccessRules.can(p, Permission.TEAM_MANAGE) || AccessRules.can(p, Permission.STUDENTS_MANAGE);
    }

    private static Long schoolOf(UserPrincipal p, Long salonId) {
        Long salon = AccessRules.isAdmin(p) && salonId != null ? salonId : p.getSalonId();
        if (salon == null) throw new IllegalArgumentException("Pick a school first");
        return salon;
    }

    private User studentFor(UserPrincipal p, Long studentId) {
        User u = users.findById(studentId == null ? -1L : studentId).orElseThrow(() -> new IllegalArgumentException("Student not found"));
        if (!u.hasRole(Role.ROLE_STUDENT)) throw new IllegalArgumentException(u.getFullName() + " is not a student");
        if (!AccessRules.isAdmin(p) && !Objects.equals(p.getSalonId(), salonOf(u))) {
            throw new AccessDeniedException("This student belongs to another school");
        }
        scope.check(p, salonOf(u), u.getUserId());
        return u;
    }

    // ------------------------------------------------------------------ the Students list

    /** Groups the Students page shows as tabs. */
    private static Set<EnrolmentStatus> group(String g) {
        if (g == null || g.isBlank() || g.equalsIgnoreCase("CURRENT")) return EnumSet.of(EnrolmentStatus.ACTIVE, EnrolmentStatus.ON_HOLD);
        if (g.equalsIgnoreCase("PAST")) return EnumSet.of(EnrolmentStatus.COMPLETED, EnrolmentStatus.WITHDRAWN);
        if (g.equalsIgnoreCase("ALL")) return EnumSet.allOf(EnrolmentStatus.class);
        try {
            return EnumSet.of(EnrolmentStatus.valueOf(g.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Show CURRENT, PAST, ALL or one status");
        }
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(Long salonId, String status, String q) {
        return list(salonId, status, q, null, null);
    }

    /**
     * @param mentor  an instructor's user id, NONE (no instructor, or one who left) or LEFT (their instructor left)
     * @param classId only students in this class
     */
    @Transactional(readOnly = true)
    public Map<String, Object> list(Long salonId, String status, String q, String mentor, Long classId) {
        UserPrincipal p = viewer();
        Long salon = schoolOf(p, salonId);
        Set<EnrolmentStatus> want = group(status);
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        SchoolSettings s = settings(salon);
        LocalDate today = counter.today(salon);

        List<User> all = scope.filter(p, salon, users.findBySalonIdAndRole(salon, Role.ROLE_STUDENT).stream().filter(u -> !placeholder(u)).toList(),
                User::getUserId);
        Set<Long> ids = all.stream().map(User::getUserId).collect(Collectors.toSet());
        Map<Long, StudentProgress> prog = ids.isEmpty() ? Map.of()
                : progressRepo.findByStudentUserIdIn(ids).stream().collect(Collectors.toMap(StudentProgress::getStudentUserId, x -> x));
        Map<Long, List<AttendanceEntry>> att = ids.isEmpty() ? Map.of()
                : entries.findByStudentUserIdIn(ids).stream().collect(Collectors.groupingBy(AttendanceEntry::getStudentUserId));
        Map<Long, Long> mentorOf = new HashMap<>();
        for (StudentMentor sm : mentors.findBySalonId(salon)) mentorOf.put(sm.getStudentUserId(), sm.getMentorUserId());
        Map<Long, String> mentorName = new HashMap<>();
        Set<Long> mentorIds = new HashSet<>(mentorOf.values());
        mentorIds.remove(null);
        Set<Long> teaching = new HashSet<>();
        if (!mentorIds.isEmpty()) users.findAllById(mentorIds).forEach(m -> {
            mentorName.put(m.getUserId(), m.getFullName());
            if (MentorAssignService.teaches(m, salon)) teaching.add(m.getUserId());
        });
        String mentorWant = mentor == null || mentor.isBlank() ? null : mentor.trim().toUpperCase(Locale.ROOT);
        Long mentorWantId = null;
        if (mentorWant != null && !mentorWant.equals("NONE") && !mentorWant.equals("LEFT")) {
            try {
                mentorWantId = Long.valueOf(mentorWant);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Filter by an instructor, NONE or LEFT");
            }
        }
        Map<Long, String> className = new HashMap<>();
        classRepo.findBySalonIdOrderByNameAsc(salon).forEach(c -> className.put(c.getId(), c.getName()));
        Map<Long, List<Long>> classesOf = new HashMap<>();
        if (!ids.isEmpty()) {
            for (var cm : classMembers.findByStudentUserIdIn(ids)) {
                if (className.containsKey(cm.getClassId())) classesOf.computeIfAbsent(cm.getStudentUserId(), k -> new ArrayList<>()).add(cm.getClassId());
            }
        }
        int needsMentor = 0, mentorLeft = 0;

        Map<String, Integer> counts = new LinkedHashMap<>();
        for (EnrolmentStatus st : EnrolmentStatus.values()) counts.put(st.name(), 0);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (User u : all) {
            StudentProgress sp = prog.get(u.getUserId());
            EnrolmentStatus st = statusOf(u, sp);
            counts.merge(st.name(), 1, Integer::sum);
            Long mid0 = mentorOf.get(u.getUserId());
            boolean left = mid0 != null && !teaching.contains(mid0);
            boolean current = st == EnrolmentStatus.ACTIVE || st == EnrolmentStatus.ON_HOLD;
            if (current && (mid0 == null || left)) needsMentor++;
            if (current && left) mentorLeft++;
            if (!want.contains(st)) continue;
            if (mentorWantId != null && !Objects.equals(mid0, mentorWantId)) continue;
            if ("NONE".equals(mentorWant) && mid0 != null && !left) continue;
            if ("LEFT".equals(mentorWant) && !left) continue;
            List<Long> myClasses = classesOf.getOrDefault(u.getUserId(), List.of());
            if (classId != null && !myClasses.contains(classId)) continue;
            String programme = sp == null ? null : sp.getProgramme();
            if (!needle.isEmpty()) {
                String hay = String.join(" ", Objects.toString(u.getFullName(), ""), Objects.toString(u.getEmail(), ""),
                        Objects.toString(u.getPhone(), ""), Objects.toString(programme, "")).toLowerCase(Locale.ROOT);
                if (!hay.contains(needle)) continue;
            }
            SchoolService.Hours h = SchoolService.hoursOf(s, sp, att.getOrDefault(u.getUserId(), List.of()), today);
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("userId", u.getUserId());
            r.put("fullName", u.getFullName());
            r.put("email", u.getEmail());
            r.put("phone", u.getPhone() == null ? null : Objects.toString(u.getCountryCode(), "+1") + " " + u.getPhone());
            r.put("avatarUrl", u.getAvatarUrl());
            r.put("status", st.name());
            r.put("label", label(st, s));
            r.put("programme", programme);
            r.put("startDate", sp == null ? null : sp.getStartDate());
            r.put("finishedOn", sp == null ? null : sp.getFinishedOn());
            r.put("statusSince", sp == null ? null : sp.getStatusSince());
            r.put("statusReason", sp == null ? null : sp.getStatusReason());
            Long mid = mentorOf.get(u.getUserId());
            r.put("mentorUserId", mid);
            r.put("mentorName", mid == null ? null : mentorName.get(mid));
            r.put("mentorLeft", left);
            r.put("classIds", myClasses);
            r.put("classes", myClasses.stream().map(className::get).sorted(String.CASE_INSENSITIVE_ORDER).toList());
            r.put("doneHours", Math.round(h.totalMin() / 6.0) / 10.0);
            r.put("requiredHours", h.requiredHours());
            r.put("percent", h.requiredHours() == 0 ? 100 : Math.min(100, (int) Math.floor(h.totalMin() * 100.0 / (h.requiredHours() * 60))));
            rows.add(r);
        }
        rows.sort(Comparator.comparing(r -> Objects.toString(r.get("fullName"), ""), String.CASE_INSENSITIVE_ORDER));
        counts.put("CURRENT", counts.get("ACTIVE") + counts.get("ON_HOLD"));
        counts.put("PAST", counts.get("COMPLETED") + counts.get("WITHDRAWN"));

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", salon);
        m.put("programmeWord", programmeWord(s));
        m.put("finishWord", finishWord(s));
        m.put("counts", counts);
        m.put("students", rows);
        m.put("canChange", canChange(p));
        m.put("needsMentor", needsMentor);
        m.put("mentorLeft", mentorLeft);
        m.put("canAssignMentors", AccessRules.isAdmin(p) || AccessRules.can(p, Permission.MENTORS_ASSIGN));
        m.put("canAssignClasses", AccessRules.isAdmin(p) || AccessRules.can(p, Permission.LESSONS_MANAGE));
        return m;
    }

    // ------------------------------------------------------------------ one student

    private static Map<String, Object> eventJson(EnrolmentEvent e, SchoolSettings s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("from", e.getFromStatus() == null ? null : e.getFromStatus().name());
        m.put("fromLabel", e.getFromStatus() == null ? null : label(e.getFromStatus(), s));
        m.put("to", e.getToStatus().name());
        m.put("toLabel", label(e.getToStatus(), s));
        m.put("effectiveOn", e.getEffectiveOn());
        m.put("reason", e.getReason());
        m.put("byName", e.getByName());
        m.put("at", e.getAt());
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(Long studentId) {
        UserPrincipal p = viewer();
        User u = studentFor(p, studentId);
        SchoolSettings s = settings(salonOf(u));
        Map<String, Object> m = block(u, progressRepo.findById(u.getUserId()).orElse(null), s);
        m.put("userId", u.getUserId());
        m.put("fullName", u.getFullName());
        m.put("accountActive", u.isActive());
        // Added by the school and hasn't chosen a password yet: the school can send the welcome link again.
        m.put("needsPassword", (u.getPasswordHash() == null || u.getPasswordHash().isBlank())
                && (u.getAuthProvider() == null || "LOCAL".equalsIgnoreCase(u.getAuthProvider())));
        m.put("history", events.findByStudentUserIdOrderByAtDescIdDesc(u.getUserId()).stream().map(e -> eventJson(e, s)).toList());
        m.put("canChange", canChange(p));
        return m;
    }

    // ------------------------------------------------------------------ changing the status

    public record ChangeInput(String status, String reason, LocalDate date) {}

    @Transactional
    public Map<String, Object> change(Long studentId, ChangeInput in) {
        UserPrincipal p = access.current();
        if (!canChange(p)) throw new AccessDeniedException("Your role doesn't allow changing a student's place at the school");
        access.requireNotSelf(studentId, "change the school status of");
        User u = access.requireCanManage(studentId);
        if (!u.hasRole(Role.ROLE_STUDENT)) throw new IllegalArgumentException(u.getFullName() + " is not a student");
        if (placeholder(u)) throw new IllegalArgumentException("This account was deleted by its owner");
        Long salon = salonOf(u);
        if (salon == null) throw new IllegalArgumentException(u.getFullName() + " isn't part of a school");

        EnrolmentStatus to;
        try {
            to = EnrolmentStatus.valueOf(Objects.toString(in == null ? null : in.status(), "").trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Choose Active, On hold, Completed or Withdrawn");
        }
        if (to == EnrolmentStatus.WAITING) throw new IllegalArgumentException("A student can't be moved back to waiting");

        StudentProgress sp = progressRepo.findById(u.getUserId())
                .orElseGet(() -> StudentProgress.builder().studentUserId(u.getUserId()).salonId(salon).build());
        EnrolmentStatus from = statusOf(u, sp);
        SchoolSettings s = settings(salon);
        if (from == to) throw new IllegalArgumentException(u.getFullName() + " is already " + label(to, s).toLowerCase(Locale.ROOT));

        String reason = in.reason() == null ? null : in.reason().trim().replaceAll("\\s+", " ");
        if (reason != null && reason.isEmpty()) reason = null;
        if (reason != null && reason.length() > 300) throw new IllegalArgumentException("The reason is up to 300 characters");
        if ((to == EnrolmentStatus.ON_HOLD || to == EnrolmentStatus.WITHDRAWN) && (reason == null || reason.length() < 3)) {
            throw new IllegalArgumentException("Say why, so the school's records show it");
        }

        LocalDate today = counter.today(salon);
        LocalDate date = null;
        if (to.past()) {
            date = in.date() == null ? today : in.date();
            if (date.isAfter(today)) throw new IllegalArgumentException("The date can't be in the future");
            if (sp.getStartDate() != null && date.isBefore(sp.getStartDate())) {
                throw new IllegalArgumentException("The date can't be before the start date (" + sp.getStartDate() + ")");
            }
        }

        // Hours stop when the student is paused or finishes.
        if (!to.current() || to == EnrolmentStatus.ON_HOLD) school.endOpenClockIn(u.getUserId());

        apply(u, sp, from, to, reason, date, p.getUserId(), p.getFullName(), today);

        if (u.isActive()) {
            if (to == EnrolmentStatus.ON_HOLD) {
                notifier.inbox(u.getUserId(), "SCHOOL", "Your place is on hold",
                        p.getFullName() + " put your place at the school on hold. " + reason, "hours");
            } else if (to == EnrolmentStatus.ACTIVE) {
                notifier.inbox(u.getUserId(), "SCHOOL", "Welcome back", "You're an active student again. Clock in as usual.", "hours");
            }
        }
        return detail(u.getUserId());
    }

    /** Saves the new status, turns the account off or on when needed, and records the change. */
    private void apply(User u, StudentProgress sp, EnrolmentStatus from, EnrolmentStatus to, String reason, LocalDate date,
                       Long byId, String byName, LocalDate today) {
        if (sp.getSalonId() == null) sp.setSalonId(salonOf(u));
        sp.setStatus(to);
        sp.setStatusSince(today);
        sp.setStatusReason(reason);
        sp.setStatusByName(byName);
        sp.setFinishedOn(to.past() ? date : null);

        boolean onlyStudent = u.getRoles() != null && u.getRoles().size() == 1 && u.hasRole(Role.ROLE_STUDENT);
        if (to.past()) {
            if (onlyStudent) {
                if (u.isActive()) {
                    u.setActive(false);
                    sp.setAccountOffByStatus(true);
                }
            } else if (u.getActiveRole() == Role.ROLE_STUDENT) {
                // They keep their other roles (e.g. client); just not the student one.
                u.getRoles().stream().filter(r -> r != Role.ROLE_STUDENT).findFirst().ifPresent(u::setActiveRole);
            }
        } else if (from.past()) {
            if (Boolean.TRUE.equals(sp.getAccountOffByStatus()) || (onlyStudent && !u.isActive())) u.setActive(true);
            sp.setAccountOffByStatus(null);
        }
        sp.setUpdatedAt(Instant.now());
        progressRepo.save(sp);
        users.save(u);
        events.save(EnrolmentEvent.builder().studentUserId(u.getUserId()).salonId(sp.getSalonId()).fromStatus(from).toStatus(to)
                .effectiveOn(date).reason(reason).byUserId(byId).byName(byName).at(Instant.now()).build());
        log.info("Student {} ({}) moved from {} to {} by {}", u.getUserId(), u.getEmail(), from, to, byName);
    }

    /**
     * Keeps statuses in step when a student's account is turned off or on from Team (or "deleted", which only turns it off):
     * off makes a current student Withdrawn; on brings a past student back to Active.
     */
    @Transactional
    public void onAccountSwitched(User u) {
        if (u == null || !u.hasRole(Role.ROLE_STUDENT) || salonOf(u) == null || placeholder(u)) return;
        StudentProgress sp = progressRepo.findById(u.getUserId())
                .orElseGet(() -> StudentProgress.builder().studentUserId(u.getUserId()).salonId(salonOf(u)).build());
        // The account has already changed, so a row from before statuses is read from the opposite of now.
        EnrolmentStatus from = sp.getStatus() != null ? sp.getStatus() : (u.isActive() ? EnrolmentStatus.WITHDRAWN : EnrolmentStatus.ACTIVE);
        UserPrincipal p = access.current();
        LocalDate today = counter.today(salonOf(u));
        if (!u.isActive() && !from.past()) {
            school.endOpenClockIn(u.getUserId());
            apply(u, sp, from, EnrolmentStatus.WITHDRAWN, "Account turned off on Team", today, p.getUserId(), p.getFullName(), today);
            sp.setAccountOffByStatus(true);
            progressRepo.save(sp);
        } else if (u.isActive() && from.past()) {
            apply(u, sp, from, EnrolmentStatus.ACTIVE, "Account turned on on Team", null, p.getUserId(), p.getFullName(), today);
        }
    }

    // ------------------------------------------------------------------ first start

    /** Gives every existing student a status once: active, or withdrawn when their account is already off. */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void backfill() {
        try {
            int n = 0;
            for (User u : users.findAllWithRole(Role.ROLE_STUDENT)) {
                Long salon = salonOf(u);
                if (salon == null || placeholder(u)) continue;
                StudentProgress sp = progressRepo.findById(u.getUserId()).orElse(null);
                if (sp != null && sp.getStatus() != null) continue;
                if (sp == null) sp = StudentProgress.builder().studentUserId(u.getUserId()).salonId(salon).build();
                EnrolmentStatus st = u.isActive() ? EnrolmentStatus.ACTIVE : EnrolmentStatus.WITHDRAWN;
                LocalDate today = counter.today(salon);
                sp.setStatus(st);
                sp.setStatusSince(today);
                sp.setStatusByName(SYSTEM);
                String reason = st == EnrolmentStatus.WITHDRAWN ? "The account was already turned off when student statuses began" : null;
                sp.setStatusReason(reason);
                if (st == EnrolmentStatus.WITHDRAWN) {
                    sp.setFinishedOn(today);
                    sp.setAccountOffByStatus(true);
                }
                sp.setUpdatedAt(Instant.now());
                progressRepo.save(sp);
                events.save(EnrolmentEvent.builder().studentUserId(u.getUserId()).salonId(salon).toStatus(st)
                        .effectiveOn(st.past() ? today : null).reason(reason).byName(SYSTEM).at(Instant.now()).build());
                n++;
            }
            if (n > 0) log.info("Gave {} existing students a school status", n);
        } catch (RuntimeException e) {
            log.warn("Could not give existing students a school status: {}", e.getMessage());
        }
    }
}
