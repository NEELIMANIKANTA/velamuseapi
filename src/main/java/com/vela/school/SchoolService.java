package com.vela.school;

import com.vela.academy.*;
import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.notify.Notifier;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.roles.PermissionResolver;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * School records: attendance and hours (students clock in and out, or count the class schedule; an instructor
 * confirms), hours left and the projected graduation date, the learning roadmap, gap suggestions from the
 * service counts, and the data for the Excel / CSV export.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SchoolService {

    static final int DEFAULT_REQUIRED_HOURS = 1500;
    static final int DEFAULT_MAX_HOURS_PER_DAY = 10;
    static final int DEFAULT_WEEKLY_HOURS = 30;
    static final int DEFAULT_BACKFILL_DAYS = 7;
    static final String DEFAULT_SCHEDULE = "MON=6,TUE=6,WED=6,THU=6,FRI=6,SAT=0,SUN=0";
    static final int MAX_STAGES = 12;
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");

    /** Default roadmap: name, description, share of the required hours at which students usually get there. */
    private static final List<Object[]> DEFAULT_STAGES = List.of(
            new Object[]{"Orientation", "Tour, safety and sanitation, school rules and your kit.", 0.0},
            new Object[]{"Junior classes", "Theory and mannequin work on the basics: cutting, colour, styling.", 0.03},
            new Object[]{"Clinic floor", "Services on real clients in the student clinic, with an instructor nearby.", 0.2},
            new Object[]{"Practical requirements", "Finish the service counts your state and school require.", 0.4},
            new Object[]{"Senior classes", "Advanced techniques, speed and building your own client list.", 0.6},
            new Object[]{"State board prep", "Mock exams and practice for the written and practical state board.", 0.85});

    private final SchoolSettingsRepository settingsRepo;
    private final StudentScope scope;
    private final AttendanceEntryRepository entries;
    private final StudentProgressRepository progressRepo;
    private final RoadmapStageRepository stagesRepo;
    private final UserRepository users;
    private final AccessRules access;
    private final PermissionResolver permissions;
    private final Notifier notifier;
    private final ServiceCounter counter;
    private final StudentClassRepository classes;
    private final StudentClassMemberRepository members;
    private final PracticeActivityRepository activities;
    private final ServiceLogRepository serviceLogs;
    private final com.vela.service.AuditLogService audit;
    private final MembershipService memberships;
    private final com.vela.placement.PlacementService placementsSvc;

    // ------------------------------------------------------------------ access

    private UserPrincipal student() {
        UserPrincipal p = access.current();
        if (!AccessRules.has(p, Role.ROLE_STUDENT)) throw new AccessDeniedException("Attendance is for students");
        if (p.getSalonId() == null) throw new IllegalArgumentException("You're not part of a school yet");
        return p;
    }

    /** A student who may add hours now: not on hold, waiting, finished or withdrawn. */
    private UserPrincipal attendingStudent() {
        UserPrincipal p = student();
        User u = users.findById(p.getUserId()).orElseThrow(() -> new IllegalArgumentException("Account not found"));
        EnrolmentStatus st = EnrolmentService.statusOf(u, progressRepo.findById(u.getUserId()).orElse(null));
        switch (st) {
            case ON_HOLD -> throw new IllegalArgumentException("Your place at the school is on hold, so hours can't be added. Ask your school.");
            case WAITING -> throw new IllegalArgumentException("Your school hasn't accepted you yet");
            case COMPLETED, WITHDRAWN -> throw new IllegalArgumentException("You're no longer a current student at this school");
            default -> {
            }
        }
        return p;
    }

    private UserPrincipal confirmer() {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p) || AccessRules.can(p, Permission.ATTENDANCE_CONFIRM)) return p;
        throw new AccessDeniedException("Your role doesn't allow confirming attendance");
    }

    private UserPrincipal viewer() {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p) || AccessRules.can(p, Permission.ATTENDANCE_CONFIRM) || AccessRules.can(p, Permission.PRACTICE_GRADE)
                || AccessRules.can(p, Permission.ANALYTICS_VIEW)) return p;
        throw new AccessDeniedException("Your role doesn't allow viewing student attendance");
    }

    private UserPrincipal director() {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p) || AccessRules.can(p, Permission.ANALYTICS_VIEW)) return p;
        throw new AccessDeniedException("Only the School Director (or the salon manager) can change the school's rules");
    }

    private static Long salonOf(UserPrincipal p, Long salonId) {
        Long salon = AccessRules.isAdmin(p) && salonId != null ? salonId : p.getSalonId();
        if (salon == null) throw new IllegalArgumentException("Pick a school first");
        return salon;
    }

    private static Long salonOf(User u) {
        return u.getSalon() != null ? u.getSalon().getSalonId() : null;
    }

    private User studentFor(UserPrincipal p, Long studentId) {
        User u = users.findById(studentId == null ? -1L : studentId).orElseThrow(() -> new IllegalArgumentException("Student not found"));
        if (!u.hasRole(Role.ROLE_STUDENT)) throw new IllegalArgumentException(u.getFullName() + " is not a student");
        if (!AccessRules.isAdmin(p) && !Objects.equals(p.getSalonId(), salonOf(u))) {
            throw new AccessDeniedException("This student belongs to another school");
        }
        if (!Objects.equals(p.getUserId(), u.getUserId())) scope.check(p, salonOf(u), u.getUserId());
        return u;
    }

    // ------------------------------------------------------------------ settings and roadmap

    SchoolSettings settings(Long salon) {
        return settingsRepo.findById(salon).orElseGet(() -> defaults(salon));
    }

    /** A school's rules before it has saved any. */
    static SchoolSettings defaults(Long salon) {
        return SchoolSettings.builder().salonId(salon)
                .requiredHours(DEFAULT_REQUIRED_HOURS).countBy(SchoolSettings.CountBy.CLOCK).maxHoursPerDay(DEFAULT_MAX_HOURS_PER_DAY)
                .weeklyTargetHours(DEFAULT_WEEKLY_HOURS).backfillDays(DEFAULT_BACKFILL_DAYS).scheduleHours(DEFAULT_SCHEDULE).build();
    }

    static Map<DayOfWeek, Integer> schedule(SchoolSettings s) {
        Map<DayOfWeek, Integer> m = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : DayOfWeek.values()) m.put(d, 0);
        String raw = s.getScheduleHours() == null ? DEFAULT_SCHEDULE : s.getScheduleHours();
        for (String part : raw.split(",")) {
            String[] kv = part.split("=");
            if (kv.length != 2) continue;
            for (DayOfWeek d : DayOfWeek.values()) {
                if (d.name().startsWith(kv[0].trim().toUpperCase(Locale.ROOT))) {
                    try {
                        m.put(d, Math.max(0, Integer.parseInt(kv[1].trim())));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return m;
    }

    private static Map<String, Object> settingsJson(SchoolSettings s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("requiredHours", s.getRequiredHours());
        m.put("countBy", s.getCountBy().name());
        m.put("maxHoursPerDay", s.getMaxHoursPerDay());
        m.put("weeklyTargetHours", s.getWeeklyTargetHours());
        m.put("backfillDays", s.getBackfillDays());
        Map<String, Integer> sched = new LinkedHashMap<>();
        schedule(s).forEach((d, h) -> sched.put(d.name().substring(0, 3), h));
        m.put("schedule", sched);
        m.put("programmeWord", EnrolmentService.programmeWord(s));
        m.put("finishWord", EnrolmentService.finishWord(s));
        m.put("ownStudentsOnly", s.isOwnStudentsOnly());
        m.put("updatedAt", s.getUpdatedAt());
        m.put("updatedByName", s.getUpdatedByName());
        return m;
    }

    /** The school's stages; the default six are added the first time a school opens its roadmap. */
    List<RoadmapStage> stages(Long salon) {
        List<RoadmapStage> list = stagesRepo.findBySalonIdOrderBySortOrderAscIdAsc(salon);
        if (!list.isEmpty()) return list;
        int required = settings(salon).getRequiredHours();
        int i = 0;
        List<RoadmapStage> made = new ArrayList<>();
        for (Object[] d : DEFAULT_STAGES) {
            made.add(stagesRepo.save(RoadmapStage.builder().salonId(salon).name((String) d[0]).description((String) d[1])
                    .sortOrder(i++).hoursTarget((int) Math.round(required * (double) d[2])).build()));
        }
        return made;
    }

    private static Map<String, Object> stageJson(RoadmapStage s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("name", s.getName());
        m.put("description", s.getDescription());
        m.put("hoursTarget", s.getHoursTarget());
        return m;
    }

    public record SettingsInput(Integer requiredHours, String countBy, Integer maxHoursPerDay, Integer weeklyTargetHours,
                                Integer backfillDays, Map<String, Integer> schedule, String programmeWord, String finishWord,
                                Boolean ownStudentsOnly) {}

    @Transactional
    public Map<String, Object> getSettings(Long salonId) {
        UserPrincipal p = access.current();
        Long salon = salonOf(p, salonId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("settings", settingsJson(settings(salon)));
        m.put("stages", stages(salon).stream().map(SchoolService::stageJson).toList());
        m.put("canChange", AccessRules.isAdmin(p) || AccessRules.can(p, Permission.ANALYTICS_VIEW));
        return m;
    }

    @Transactional
    public Map<String, Object> saveSettings(Long salonId, SettingsInput in) {
        UserPrincipal p = director();
        Long salon = salonOf(p, salonId);
        SchoolSettings s = settings(salon);
        if (in.requiredHours() != null) {
            if (in.requiredHours() < 100 || in.requiredHours() > 3000) throw new IllegalArgumentException("Required hours must be 100 to 3,000");
            s.setRequiredHours(in.requiredHours());
        }
        if (in.countBy() != null) {
            try {
                s.setCountBy(SchoolSettings.CountBy.valueOf(in.countBy().trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Hours count by clock-in (CLOCK) or by class schedule (SCHEDULE)");
            }
        }
        if (in.maxHoursPerDay() != null) {
            if (in.maxHoursPerDay() < 1 || in.maxHoursPerDay() > 16) throw new IllegalArgumentException("Daily limit must be 1 to 16 hours");
            s.setMaxHoursPerDay(in.maxHoursPerDay());
        }
        if (in.weeklyTargetHours() != null) {
            if (in.weeklyTargetHours() < 1 || in.weeklyTargetHours() > 80) throw new IllegalArgumentException("Planned hours a week must be 1 to 80");
            s.setWeeklyTargetHours(in.weeklyTargetHours());
        }
        if (in.backfillDays() != null) {
            if (in.backfillDays() < 0 || in.backfillDays() > 31) throw new IllegalArgumentException("Missed days can go back 0 to 31 days");
            s.setBackfillDays(in.backfillDays());
        }
        if (in.schedule() != null) {
            Map<DayOfWeek, Integer> cur = schedule(s);
            for (var e : in.schedule().entrySet()) {
                DayOfWeek d = Arrays.stream(DayOfWeek.values()).filter(x -> x.name().startsWith(e.getKey().trim().toUpperCase(Locale.ROOT)))
                        .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown day " + e.getKey()));
                int h = e.getValue() == null ? 0 : e.getValue();
                if (h < 0 || h > 16) throw new IllegalArgumentException("Class hours must be 0 to 16 a day");
                cur.put(d, h);
            }
            s.setScheduleHours(cur.entrySet().stream().map(e -> e.getKey().name().substring(0, 3) + "=" + e.getValue()).collect(Collectors.joining(",")));
        }
        if (in.programmeWord() != null) {
            String w = in.programmeWord().trim().replaceAll("\\s+", " ");
            if (w.length() < 2 || w.length() > 40) throw new IllegalArgumentException("The programme name must be 2 to 40 characters");
            s.setProgrammeWord(w);
        }
        if (in.finishWord() != null) {
            String w = in.finishWord().trim();
            String match = EnrolmentService.FINISH_WORDS.stream().filter(x -> x.equalsIgnoreCase(w)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Finishing is called Completed or Graduated"));
            s.setFinishWord(match);
        }
        if (in.ownStudentsOnly() != null) s.setOwnStudentsOnly(in.ownStudentsOnly());
        for (int h : schedule(s).values()) {
            if (h > s.getMaxHoursPerDay()) throw new IllegalArgumentException("A class day can't be longer than the daily limit of " + s.getMaxHoursPerDay() + " hours");
        }
        s.setUpdatedAt(Instant.now());
        s.setUpdatedByName(p.getFullName());
        settingsRepo.save(s);
        return getSettings(salon);
    }

    public record StageInput(Long id, String name, String description, Integer hoursTarget) {}

    public record RoadmapInput(List<StageInput> stages) {}

    @Transactional
    public Map<String, Object> saveRoadmap(Long salonId, RoadmapInput in) {
        UserPrincipal p = director();
        Long salon = salonOf(p, salonId);
        List<StageInput> list = in == null || in.stages() == null ? List.of() : in.stages();
        if (list.isEmpty()) throw new IllegalArgumentException("Keep at least one stage");
        if (list.size() > MAX_STAGES) throw new IllegalArgumentException("Up to " + MAX_STAGES + " stages");
        int required = settings(salon).getRequiredHours();
        Set<String> names = new HashSet<>();
        for (StageInput s : list) {
            String n = s.name() == null ? "" : s.name().trim();
            if (n.isEmpty()) throw new IllegalArgumentException("Every stage needs a name");
            if (n.length() > 80) throw new IllegalArgumentException("Stage names are up to 80 characters");
            if (s.description() != null && s.description().trim().length() > 300) throw new IllegalArgumentException("Descriptions are up to 300 characters");
            if (!names.add(n.toLowerCase(Locale.ROOT))) throw new IllegalArgumentException("Two stages are called " + n);
            if (s.hoursTarget() != null && (s.hoursTarget() < 0 || s.hoursTarget() > required)) {
                throw new IllegalArgumentException(n + ": hours must be 0 to " + required);
            }
        }
        Map<Long, RoadmapStage> existing = stages(salon).stream().collect(Collectors.toMap(RoadmapStage::getId, x -> x));
        Set<Long> kept = new HashSet<>();
        int i = 0;
        for (StageInput s : list) {
            RoadmapStage st = s.id() != null && existing.containsKey(s.id()) ? existing.get(s.id())
                    : RoadmapStage.builder().salonId(salon).build();
            st.setName(s.name().trim());
            st.setDescription(s.description() == null || s.description().isBlank() ? null : s.description().trim());
            st.setHoursTarget(s.hoursTarget());
            st.setSortOrder(i++);
            kept.add(stagesRepo.save(st).getId());
        }
        List<Long> removed = existing.keySet().stream().filter(id -> !kept.contains(id)).toList();
        if (!removed.isEmpty()) {
            // Students on a removed stage go back to the start of the roadmap until an instructor moves them.
            for (StudentProgress sp : progressRepo.findAll()) {
                if (sp.getStageId() != null && removed.contains(sp.getStageId())) {
                    sp.setStageId(null);
                    sp.setStageSince(null);
                    progressRepo.save(sp);
                }
            }
            stagesRepo.deleteAllById(removed);
        }
        return getSettings(salon);
    }

    // ------------------------------------------------------------------ hours

    /** Hours done, left, the weekly pace and the projected graduation date. */
    record Hours(int confirmedMin, int pendingMin, int transferMin, int requiredHours, double weeklyHours, boolean fromPlan,
                 LocalDate projected, LocalDate planned, int plannedWeekly, int daysLast30) {
        int totalMin() {
            return confirmedMin + transferMin;
        }

        int remainingMin() {
            return Math.max(0, requiredHours * 60 - totalMin());
        }
    }

    static Hours hoursOf(SchoolSettings s, StudentProgress prog, List<AttendanceEntry> list, LocalDate today) {
        int confirmed = 0, pending = 0;
        // The pace counts from the last 4 weeks, or from the start date / first recorded day if later.
        LocalDate from = today.minusDays(27);
        if (prog != null && prog.getStartDate() != null && prog.getStartDate().isAfter(from)) from = prog.getStartDate();
        LocalDate firstDay = list.stream().filter(e -> e.getStatus() == AttendanceEntry.Status.CONFIRMED || e.getStatus() == AttendanceEntry.Status.PENDING)
                .map(AttendanceEntry::getDay).min(Comparator.naturalOrder()).orElse(null);
        if (firstDay != null && firstDay.isAfter(from)) from = firstDay;
        int recent = 0;
        Set<LocalDate> days = new HashSet<>();
        for (AttendanceEntry e : list) {
            if (e.getStatus() == AttendanceEntry.Status.CONFIRMED) {
                confirmed += e.getMinutes();
                if (!e.getDay().isBefore(from) && !e.getDay().isAfter(today)) recent += e.getMinutes();
            } else if (e.getStatus() == AttendanceEntry.Status.PENDING) {
                pending += e.getMinutes();
            }
            if ((e.getStatus() == AttendanceEntry.Status.CONFIRMED || e.getStatus() == AttendanceEntry.Status.PENDING)
                    && !e.getDay().isBefore(today.minusDays(29))) days.add(e.getDay());
        }
        int transfer = prog == null ? 0 : prog.getTransferMinutes();
        long span = ChronoUnit.DAYS.between(from, today) + 1;
        boolean fromPlan = span < 14 || recent == 0;
        double weekly = fromPlan ? s.getWeeklyTargetHours() : recent / 60.0 / (span / 7.0);
        if (weekly < 0.5) {
            weekly = s.getWeeklyTargetHours();
            fromPlan = true;
        }
        int remaining = Math.max(0, s.getRequiredHours() * 60 - confirmed - transfer);
        LocalDate projected = remaining == 0 ? null : today.plusDays((long) Math.ceil(remaining / 60.0 / weekly * 7));
        LocalDate planned = remaining == 0 ? null : today.plusDays((long) Math.ceil(remaining / 60.0 / s.getWeeklyTargetHours() * 7));
        return new Hours(confirmed, pending, transfer, s.getRequiredHours(), weekly, fromPlan, projected, planned,
                s.getWeeklyTargetHours(), days.size());
    }

    private static double h1(int minutes) {
        return Math.round(minutes / 6.0) / 10.0;
    }

    static Map<String, Object> hoursJson(Hours h) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("requiredHours", h.requiredHours());
        m.put("confirmedHours", h1(h.confirmedMin()));
        m.put("transferHours", h1(h.transferMin()));
        m.put("doneHours", h1(h.totalMin()));
        m.put("pendingHours", h1(h.pendingMin()));
        m.put("remainingHours", h1(h.remainingMin()));
        m.put("percent", h.requiredHours() == 0 ? 100 : Math.min(100, (int) Math.floor(h.totalMin() * 100.0 / (h.requiredHours() * 60))));
        m.put("weeklyHours", Math.round(h.weeklyHours() * 10) / 10.0);
        m.put("weeklyBasis", h.fromPlan() ? "PLAN" : "RECENT");
        m.put("projectedGraduation", h.projected());
        // At the school's planned hours a week (shown when the student's own pace is slower).
        m.put("plannedGraduation", h.planned());
        m.put("plannedWeeklyHours", h.plannedWeekly());
        m.put("behindPlan", !h.fromPlan() && h.weeklyHours() < h.plannedWeekly() * 0.8);
        m.put("finished", h.remainingMin() == 0);
        m.put("daysLast30", h.daysLast30());
        return m;
    }

    private Map<String, Object> entryJson(AttendanceEntry e, UserPrincipal viewer) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.getId());
        m.put("studentUserId", e.getStudentUserId());
        m.put("studentName", e.getStudentName());
        m.put("day", e.getDay());
        m.put("start", e.getStartAt() == null ? null : e.getStartAt().format(HM));
        m.put("end", e.getEndAt() == null ? null : e.getEndAt().format(HM));
        m.put("minutes", e.getMinutes());
        m.put("hours", h1(e.getMinutes()));
        m.put("source", e.getSource().name());
        m.put("status", e.getStatus().name());
        m.put("note", e.getNote());
        m.put("autoClosed", e.isAutoClosed());
        m.put("addedByName", e.getAddedByName());
        m.put("confirmedByName", e.getConfirmedByName());
        m.put("rejectReason", e.getRejectReason());
        m.put("placementId", e.getPlacementId());
        m.put("placeName", e.getPlaceName());
        boolean own = viewer != null && Objects.equals(viewer.getUserId(), e.getStudentUserId());
        m.put("canDelete", own && (e.getStatus() == AttendanceEntry.Status.PENDING || e.getStatus() == AttendanceEntry.Status.OPEN)
                && e.getSource() != AttendanceEntry.Source.STAFF);
        return m;
    }

    // ------------------------------------------------------------------ roadmap position and gap suggestions

    private Map<String, Object> roadmapJson(Long salon, StudentProgress prog, Hours h) {
        List<RoadmapStage> list = stages(salon);
        int current = 0;
        if (prog != null && prog.getStageId() != null) {
            for (int i = 0; i < list.size(); i++) if (Objects.equals(list.get(i).getId(), prog.getStageId())) current = i;
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            Map<String, Object> m = stageJson(list.get(i));
            m.put("state", i < current ? "DONE" : i == current ? "CURRENT" : "NEXT");
            out.add(m);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("stages", out);
        r.put("currentStageId", list.isEmpty() ? null : list.get(current).getId());
        r.put("currentStage", list.isEmpty() ? null : list.get(current).getName());
        r.put("stageSince", prog == null ? null : prog.getStageSince());
        r.put("stageSetByName", prog == null ? null : prog.getStageSetByName());
        RoadmapStage next = current + 1 < list.size() ? list.get(current + 1) : null;
        r.put("readyForNext", next != null && next.getHoursTarget() != null && next.getHoursTarget() > 0
                && h.totalMin() >= next.getHoursTarget() * 60 ? next.getName() : null);
        return r;
    }

    private record Svc(String name, int count, Integer goal) {}

    /**
     * Up to three services a student should practise: ones far behind their goal, or far behind the service
     * they do most ("40 women's haircuts, only 3 men's haircuts"), with how many to aim for this week.
     */
    List<Map<String, Object>> gaps(Long salon, List<ServiceLog> logs, LocalDate projected, LocalDate today) {
        List<PracticeActivity> rows = activities.findBySalonIdOrderBySortOrderAscIdAsc(salon);
        List<String> names = rows.isEmpty() ? AcademyService.DEFAULT_ACTIVITIES : rows.stream().map(PracticeActivity::getName).toList();
        Map<String, Integer> goals = new HashMap<>();
        for (PracticeActivity a : rows) if (a.getGoal() != null && a.getGoal() > 0) goals.put(key(a.getName()), a.getGoal());
        Map<String, Integer> counts = new HashMap<>();
        for (ServiceLog l : logs) {
            if (l.getStatus() != ServiceLog.Status.CONFIRMED) continue;
            counts.merge(key(l.getService()), l.getQuantity() == null ? 1 : l.getQuantity(), Integer::sum);
        }
        List<Svc> svcs = names.stream().map(n -> new Svc(n, counts.getOrDefault(key(n), 0), goals.get(key(n)))).toList();
        Svc top = svcs.stream().max(Comparator.comparingInt(Svc::count)).orElse(null);
        long weeksLeft = projected == null ? 12 : Math.max(1, ChronoUnit.WEEKS.between(today, projected));
        List<Object[]> found = new ArrayList<>();
        for (Svc s : svcs) {
            boolean behindGoal = s.goal() != null && s.count() < s.goal();
            boolean lopsided = top != null && top.count() >= 10 && s != top && s.count() * 5 <= top.count();
            if (!behindGoal && !lopsided) continue;
            double ratio = behindGoal ? s.count() / (double) s.goal() : s.count() / (double) top.count();
            int need = behindGoal ? s.goal() - s.count() : Math.max(1, (int) Math.ceil(top.count() * 0.25) - s.count());
            int perWeek = (int) Math.max(1, Math.min(5, Math.ceil(need / (double) weeksLeft)));
            String message = lopsided
                    ? top.count() + " " + top.name() + " done, but only " + s.count() + " " + s.name() + (behindGoal ? " (goal " + s.goal() + ")" : "")
                    : s.count() + " of " + s.goal() + " " + s.name() + " so far";
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("service", s.name());
            m.put("done", s.count());
            m.put("goal", s.goal());
            m.put("message", message);
            m.put("suggestion", "Practise " + s.name() + ": aim for " + perWeek + " this week, on a mannequin or a clinic client.");
            m.put("perWeek", perWeek);
            found.add(new Object[]{ratio, m});
        }
        found.sort(Comparator.comparingDouble(o -> (double) o[0]));
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < Math.min(3, found.size()); i++) {
            @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) found.get(i)[1];
            out.add(m);
        }
        return out;
    }

    static String key(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ one student's page (student and staff)

    private Map<String, Object> studentPage(User u, UserPrincipal viewer, boolean staff) {
        // Staff see their own school's record of the student; the student sees the school they're in now.
        Long salon = EnrolmentService.viewSchool(viewer, u);
        boolean elsewhere = !Objects.equals(salon, salonOf(u));
        SchoolSettings s = settings(salon);
        LocalDate today = counter.today(salon);
        List<AttendanceEntry> list = entries.findByStudentUserIdOrderByDayDescIdDesc(u.getUserId()).stream()
                .filter(e -> EnrolmentService.atSchool(e.getSalonId(), salon, u)).toList();
        StudentProgress prog = elsewhere ? memberships.keptProgress(salon, List.of(u.getUserId())).get(u.getUserId())
                : progressRepo.findById(u.getUserId()).orElse(null);
        Hours h = hoursOf(s, prog, list, today);
        Map<String, Object> m = new LinkedHashMap<>();
        Map<String, Object> st = new LinkedHashMap<>();
        st.put("userId", u.getUserId());
        st.put("fullName", u.getFullName());
        st.put("email", u.getEmail());
        m.put("student", st);
        m.put("today", today);
        m.put("settings", settingsJson(s));
        int scheduledToday = schedule(s).getOrDefault(today.getDayOfWeek(), 0);
        m.put("scheduledToday", scheduledToday);
        AttendanceEntry open = list.stream().filter(e -> e.getStatus() == AttendanceEntry.Status.OPEN).findFirst().orElse(null);
        m.put("open", open == null ? null : entryJson(open, viewer));
        int usedToday = list.stream().filter(e -> e.getDay().equals(today) && e.getStatus() != AttendanceEntry.Status.REJECTED
                && e.getStatus() != AttendanceEntry.Status.OPEN).mapToInt(AttendanceEntry::getMinutes).sum();
        m.put("todayHours", h1(usedToday));
        boolean clock = s.getCountBy() == SchoolSettings.CountBy.CLOCK;
        boolean attending = EnrolmentService.statusOf(u, prog) == EnrolmentStatus.ACTIVE;
        m.put("canAddHours", !staff && attending);
        m.put("canClockIn", !staff && attending && clock && open == null && usedToday < s.getMaxHoursPerDay() * 60);
        m.put("canCheckIn", !staff && attending && !clock && scheduledToday > 0 && list.stream().noneMatch(e -> e.getDay().equals(today)
                && e.getSource() == AttendanceEntry.Source.SCHEDULE && e.getStatus() != AttendanceEntry.Status.REJECTED));
        m.put("hours", hoursJson(h));
        m.put("enrolment", EnrolmentService.block(u, prog, s));
        m.put("roadmap", roadmapJson(salon, prog, h));
        m.put("suggestions", gaps(salon, serviceLogs.findByStudentUserIdOrderByPerformedOnDescIdDesc(u.getUserId()).stream()
                .filter(l -> EnrolmentService.atSchool(l.getSalonId(), salon, u)).toList(), h.projected(), today));
        m.put("nowAt", elsewhere ? memberships.currentSchoolName(u) : null);
        List<Map<String, Object>> placed = placementsSvc.forStudent(u.getUserId(), salon);
        boolean roomToday = usedToday < s.getMaxHoursPerDay() * 60;
        for (Map<String, Object> x : placed) {
            x.put("canClockIn", !staff && !elsewhere && attending && open == null && roomToday && Boolean.TRUE.equals(x.get("today")));
        }
        m.put("placements", placed);
        m.put("entries", list.stream().limit(60).map(e -> entryJson(e, viewer)).toList());
        Map<String, Object> pr = new LinkedHashMap<>();
        pr.put("startDate", prog == null ? null : prog.getStartDate());
        pr.put("transferHours", prog == null ? 0 : h1(prog.getTransferMinutes()));
        pr.put("stageId", prog == null ? null : prog.getStageId());
        m.put("progress", pr);
        return m;
    }

    @Transactional
    public Map<String, Object> me() {
        UserPrincipal p = student();
        User u = users.findById(p.getUserId()).orElseThrow(() -> new IllegalArgumentException("Account not found"));
        return studentPage(u, p, false);
    }

    @Transactional
    public Map<String, Object> studentDetail(Long studentId) {
        UserPrincipal p = viewer();
        User u = users.findById(studentId == null ? -1L : studentId).orElseThrow(() -> new IllegalArgumentException("Student not found"));
        boolean elsewhere = EnrolmentService.elsewhere(p, u);
        if (elsewhere) scope.check(p, p.getSalonId(), u.getUserId());
        Map<String, Object> m = studentPage(elsewhere ? u : studentFor(p, studentId), p, true);
        m.put("canConfirm", !elsewhere && (AccessRules.isAdmin(p) || AccessRules.can(p, Permission.ATTENDANCE_CONFIRM)));
        return m;
    }

    // ------------------------------------------------------------------ student actions

    private int usedOn(Long studentId, LocalDate day, Long exceptId) {
        return entries.findByStudentUserIdAndDay(studentId, day).stream()
                .filter(e -> !Objects.equals(e.getId(), exceptId) && e.getStatus() != AttendanceEntry.Status.REJECTED
                        && e.getStatus() != AttendanceEntry.Status.OPEN)
                .mapToInt(AttendanceEntry::getMinutes).sum();
    }

    private LocalDateTime now(Long salon) {
        return LocalDateTime.now(counter.zone(salon)).withSecond(0).withNano(0);
    }

    @Transactional
    public Map<String, Object> clockIn() {
        return clockIn(null);
    }

    /** Clocks in at school, or (with a placement) at the partner salon: those hours count here, marked with the salon. */
    @Transactional
    public Map<String, Object> clockIn(Long placementId) {
        UserPrincipal p = attendingStudent();
        Long salon = p.getSalonId();
        SchoolSettings s = settings(salon);
        com.vela.placement.Placement pl = placementId == null ? null
                : placementsSvc.studentPlacement(p.getUserId(), placementId, counter.today(salon), true);
        if (pl != null && !Objects.equals(pl.getSchoolId(), salon)) throw new IllegalArgumentException("This placement is from another school");
        if (pl == null && s.getCountBy() != SchoolSettings.CountBy.CLOCK) throw new IllegalArgumentException("Your school counts hours by the class schedule. Tap I'm here instead.");
        if (entries.findFirstByStudentUserIdAndStatus(p.getUserId(), AttendanceEntry.Status.OPEN).isPresent()) {
            throw new IllegalArgumentException("You're already clocked in");
        }
        LocalDateTime now = now(salon);
        if (usedOn(p.getUserId(), now.toLocalDate(), null) >= s.getMaxHoursPerDay() * 60) {
            throw new IllegalArgumentException("You've reached today's limit of " + s.getMaxHoursPerDay() + " hours");
        }
        entries.save(AttendanceEntry.builder().salonId(salon).studentUserId(p.getUserId()).studentName(p.getFullName())
                .day(now.toLocalDate()).startAt(now).minutes(0).source(AttendanceEntry.Source.CLOCK).status(AttendanceEntry.Status.OPEN)
                .addedByUserId(p.getUserId()).addedByName(p.getFullName()).createdAt(Instant.now())
                .placementId(pl == null ? null : pl.getId()).placeName(pl == null ? null : placementsSvc.salonName(pl)).build());
        return me();
    }

    /** Ends a clock-in at [end] (capped at the daily limit). Under a minute nothing is kept. Returns false then. */
    private boolean close(AttendanceEntry e, LocalDateTime end, SchoolSettings s, boolean auto) {
        LocalDateTime dayEnd = e.getDay().atTime(23, 59);
        if (end.isAfter(dayEnd)) end = dayEnd;
        long mins = Math.max(0, Duration.between(e.getStartAt(), end).toMinutes());
        int room = Math.max(0, s.getMaxHoursPerDay() * 60 - usedOn(e.getStudentUserId(), e.getDay(), e.getId()));
        int minutes = (int) Math.min(mins, room);
        if (minutes < 1) {
            entries.delete(e);
            return false;
        }
        e.setEndAt(e.getStartAt().plusMinutes(minutes));
        e.setMinutes(minutes);
        e.setStatus(AttendanceEntry.Status.PENDING);
        e.setAutoClosed(auto);
        if (auto) e.setNote("Clocked out automatically at the daily limit or the end of the day");
        entries.save(e);
        return true;
    }

    /** Ends the student's clock-in now, if they have one (they were put on hold, finished or left). */
    void endOpenClockIn(Long studentId) {
        entries.findFirstByStudentUserIdAndStatus(studentId, AttendanceEntry.Status.OPEN)
                .ifPresent(e -> close(e, now(e.getSalonId()), settings(e.getSalonId()), false));
    }

    @Transactional
    public Map<String, Object> clockOut() {
        UserPrincipal p = student();
        AttendanceEntry e = entries.findFirstByStudentUserIdAndStatus(p.getUserId(), AttendanceEntry.Status.OPEN)
                .orElseThrow(() -> new IllegalArgumentException("You're not clocked in"));
        boolean kept = close(e, now(e.getSalonId()), settings(e.getSalonId()), false);
        Map<String, Object> m = me();
        m.put("message", !kept ? "Less than a minute, so nothing was recorded."
                : e.getPlaceName() != null ? "Clocked out. " + e.getPlaceName() + " confirms the hours." : "Clocked out. Your instructor confirms the hours.");
        return m;
    }

    /** Schedule mode: today counts the class hours on the schedule. */
    @Transactional
    public Map<String, Object> checkIn() {
        UserPrincipal p = attendingStudent();
        Long salon = p.getSalonId();
        SchoolSettings s = settings(salon);
        if (s.getCountBy() != SchoolSettings.CountBy.SCHEDULE) throw new IllegalArgumentException("Your school counts hours by clock-in. Tap Clock in instead.");
        LocalDate today = counter.today(salon);
        int hours = schedule(s).getOrDefault(today.getDayOfWeek(), 0);
        if (hours <= 0) throw new IllegalArgumentException("There's no class on the schedule today");
        boolean already = entries.findByStudentUserIdAndDay(p.getUserId(), today).stream()
                .anyMatch(e -> e.getSource() == AttendanceEntry.Source.SCHEDULE && e.getStatus() != AttendanceEntry.Status.REJECTED);
        if (already) throw new IllegalArgumentException("You're already marked here today");
        int minutes = Math.min(hours * 60, Math.max(0, s.getMaxHoursPerDay() * 60 - usedOn(p.getUserId(), today, null)));
        if (minutes < 1) throw new IllegalArgumentException("You've reached today's limit of " + s.getMaxHoursPerDay() + " hours");
        entries.save(AttendanceEntry.builder().salonId(salon).studentUserId(p.getUserId()).studentName(p.getFullName())
                .day(today).minutes(minutes).source(AttendanceEntry.Source.SCHEDULE).status(AttendanceEntry.Status.PENDING)
                .addedByUserId(p.getUserId()).addedByName(p.getFullName()).createdAt(Instant.now()).build());
        return me();
    }

    public record EntryInput(Long studentId, LocalDate day, String start, String end, Double hours, String note) {}

    private static LocalTime time(String s, String what) {
        try {
            return LocalTime.parse(s.trim(), HM);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new IllegalArgumentException(what + " must look like 08:30");
        }
    }

    /** Fills day, times and minutes from the input, checking the school's rules. */
    private void fill(AttendanceEntry e, EntryInput in, SchoolSettings s, LocalDate today, LocalDateTime now) {
        if (in.day() == null) throw new IllegalArgumentException("Pick the day");
        if (in.day().isAfter(today)) throw new IllegalArgumentException("You can't add hours for a future day");
        int minutes;
        if (in.start() != null && !in.start().isBlank()) {
            LocalTime a = time(in.start(), "Start"), b = time(in.end(), "End");
            if (!b.isAfter(a)) throw new IllegalArgumentException("The end must be after the start");
            if (in.day().equals(today) && in.day().atTime(b).isAfter(now)) throw new IllegalArgumentException("The end can't be later than now");
            minutes = (int) Duration.between(a, b).toMinutes();
            e.setStartAt(in.day().atTime(a));
            e.setEndAt(in.day().atTime(b));
            for (AttendanceEntry o : entries.findByStudentUserIdAndDay(e.getStudentUserId(), in.day())) {
                if (Objects.equals(o.getId(), e.getId()) || o.getStatus() == AttendanceEntry.Status.REJECTED || o.getStartAt() == null) continue;
                LocalDateTime oEnd = o.getEndAt() != null ? o.getEndAt() : now;
                if (e.getStartAt().isBefore(oEnd) && o.getStartAt().isBefore(e.getEndAt())) {
                    throw new IllegalArgumentException("These times overlap hours already recorded that day (" + o.getStartAt().format(HM) + "–" + oEnd.format(HM) + ")");
                }
            }
        } else if (in.hours() != null) {
            minutes = (int) Math.round(in.hours() * 60);
            e.setStartAt(null);
            e.setEndAt(null);
        } else {
            throw new IllegalArgumentException("Add the start and end times, or the hours");
        }
        if (minutes < 1) throw new IllegalArgumentException("Add at least one minute");
        int used = usedOn(e.getStudentUserId(), in.day(), e.getId());
        if (used + minutes > s.getMaxHoursPerDay() * 60) {
            throw new IllegalArgumentException("That's more than the school's limit of " + s.getMaxHoursPerDay() + " hours on " + in.day()
                    + (used > 0 ? " (" + h1(used) + " hours are already recorded)" : ""));
        }
        e.setDay(in.day());
        e.setMinutes(minutes);
        String note = in.note() == null ? null : in.note().trim();
        if (note != null && note.length() > 300) throw new IllegalArgumentException("Notes are up to 300 characters");
        e.setNote(note == null || note.isEmpty() ? null : note);
    }

    /** A student adds a missed day (waits for an instructor), or staff add hours for a student (counted at once). */
    @Transactional
    public Map<String, Object> addEntry(EntryInput in) {
        UserPrincipal p = access.current();
        boolean forStudent = in.studentId() != null && !Objects.equals(in.studentId(), p.getUserId());
        if (forStudent) {
            confirmer();
            User u = studentFor(p, in.studentId());
            Long salon = salonOf(u);
            SchoolSettings s = settings(salon);
            AttendanceEntry e = AttendanceEntry.builder().salonId(salon).studentUserId(u.getUserId()).studentName(u.getFullName())
                    .source(AttendanceEntry.Source.STAFF).status(AttendanceEntry.Status.CONFIRMED)
                    .addedByUserId(p.getUserId()).addedByName(p.getFullName())
                    .confirmedByUserId(p.getUserId()).confirmedByName(p.getFullName()).confirmedAt(Instant.now())
                    .createdAt(Instant.now()).build();
            fill(e, in, s, counter.today(salon), now(salon));
            entries.save(e);
            return entryJson(e, p);
        }
        attendingStudent();
        Long salon = p.getSalonId();
        SchoolSettings s = settings(salon);
        LocalDate today = counter.today(salon);
        if (in.day() != null && in.day().isBefore(today.minusDays(s.getBackfillDays()))) {
            throw new IllegalArgumentException("You can add missed days from the last " + s.getBackfillDays() + " days. Ask your instructor for older ones.");
        }
        if (in.note() == null || in.note().isBlank()) throw new IllegalArgumentException("Say why it was missed (e.g. forgot to clock in)");
        AttendanceEntry e = AttendanceEntry.builder().salonId(salon).studentUserId(p.getUserId()).studentName(p.getFullName())
                .source(AttendanceEntry.Source.MISSED).status(AttendanceEntry.Status.PENDING)
                .addedByUserId(p.getUserId()).addedByName(p.getFullName()).createdAt(Instant.now()).build();
        fill(e, in, s, today, now(salon));
        entries.save(e);
        for (User staff : permissions.staffWith(salon, Permission.ATTENDANCE_CONFIRM)) {
            notifier.inbox(staff.getUserId(), "ATTENDANCE", p.getFullName() + " added a missed day",
                    e.getDay() + ": " + h1(e.getMinutes()) + " hours. " + e.getNote(), "attendance");
        }
        return entryJson(e, p);
    }

    @Transactional
    public void deleteEntry(Long id) {
        UserPrincipal p = access.current();
        AttendanceEntry e = entries.findById(id == null ? -1L : id).orElseThrow(() -> new IllegalArgumentException("Entry not found"));
        boolean own = Objects.equals(e.getStudentUserId(), p.getUserId());
        if (own && e.getSource() != AttendanceEntry.Source.STAFF
                && (e.getStatus() == AttendanceEntry.Status.PENDING || e.getStatus() == AttendanceEntry.Status.OPEN)) {
            entries.delete(e);
            return;
        }
        if (own) throw new AccessDeniedException("Confirmed hours can only be changed by an instructor");
        UserPrincipal c = confirmer();
        if (!AccessRules.isAdmin(c) && !Objects.equals(c.getSalonId(), e.getSalonId())) throw new AccessDeniedException("This entry belongs to another school");
        entries.delete(e);
    }

    // ------------------------------------------------------------------ instructor actions

    private AttendanceEntry ofMySchool(Long id, UserPrincipal p) {
        AttendanceEntry e = entries.findById(id == null ? -1L : id).orElseThrow(() -> new IllegalArgumentException("Entry not found"));
        if (!AccessRules.isAdmin(p) && !Objects.equals(p.getSalonId(), e.getSalonId())) throw new AccessDeniedException("This entry belongs to another school");
        scope.check(p, e.getSalonId(), e.getStudentUserId());
        return e;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> pending(Long salonId) {
        UserPrincipal p = confirmer();
        Long salon = salonOf(p, salonId);
        // hours at a partner salon are confirmed by the salon, not here
        return scope.filter(p, salon, entries.findBySalonIdAndStatusInOrderByDayAscIdAsc(salon,
                        List.of(AttendanceEntry.Status.PENDING, AttendanceEntry.Status.OPEN)), AttendanceEntry::getStudentUserId)
                .stream().filter(e -> e.getPlacementId() == null).map(e -> entryJson(e, p)).toList();
    }

    private static void notPlacement(AttendanceEntry e) {
        if (e.getPlacementId() != null && e.getStatus() == AttendanceEntry.Status.PENDING) {
            throw new IllegalArgumentException(e.getPlaceName() + " confirms the hours worked there");
        }
    }

    private void confirmOne(AttendanceEntry e, UserPrincipal p) {
        notPlacement(e);
        if (e.getStatus() == AttendanceEntry.Status.OPEN) throw new IllegalArgumentException(e.getStudentName() + " is still clocked in");
        if (e.getStatus() == AttendanceEntry.Status.CONFIRMED) return;
        e.setStatus(AttendanceEntry.Status.CONFIRMED);
        e.setConfirmedByUserId(p.getUserId());
        e.setConfirmedByName(p.getFullName());
        e.setConfirmedAt(Instant.now());
        e.setRejectReason(null);
        entries.save(e);
    }

    @Transactional
    public Map<String, Object> confirm(Long id) {
        UserPrincipal p = confirmer();
        AttendanceEntry e = ofMySchool(id, p);
        confirmOne(e, p);
        return entryJson(e, p);
    }

    public record IdsInput(List<Long> ids) {}

    @Transactional
    public Map<String, Object> confirmMany(IdsInput in) {
        UserPrincipal p = confirmer();
        int n = 0;
        for (Long id : in == null || in.ids() == null ? List.<Long>of() : in.ids()) {
            AttendanceEntry e = ofMySchool(id, p);
            if (e.getStatus() == AttendanceEntry.Status.PENDING && e.getPlacementId() == null) {
                confirmOne(e, p);
                n++;
            }
        }
        return Map.of("confirmed", n);
    }

    public record RejectInput(String reason) {}

    @Transactional
    public Map<String, Object> reject(Long id, RejectInput in) {
        UserPrincipal p = confirmer();
        AttendanceEntry e = ofMySchool(id, p);
        String reason = in == null || in.reason() == null ? "" : in.reason().trim();
        if (reason.isEmpty()) throw new IllegalArgumentException("Say why, so the student knows");
        if (reason.length() > 300) throw new IllegalArgumentException("Up to 300 characters");
        notPlacement(e);
        if (e.getStatus() == AttendanceEntry.Status.OPEN) throw new IllegalArgumentException(e.getStudentName() + " is still clocked in");
        e.setStatus(AttendanceEntry.Status.REJECTED);
        e.setRejectReason(reason);
        e.setConfirmedByUserId(p.getUserId());
        e.setConfirmedByName(p.getFullName());
        e.setConfirmedAt(Instant.now());
        entries.save(e);
        notifier.inbox(e.getStudentUserId(), "ATTENDANCE", "Hours not counted: " + e.getDay(), p.getFullName() + ": " + reason, "hours");
        return entryJson(e, p);
    }

    /** Staff correct an entry's times or hours; it then counts as confirmed by them. */
    @Transactional
    public Map<String, Object> correct(Long id, EntryInput in) {
        UserPrincipal p = confirmer();
        AttendanceEntry e = ofMySchool(id, p);
        SchoolSettings s = settings(e.getSalonId());
        fill(e, new EntryInput(null, in.day() != null ? in.day() : e.getDay(), in.start(), in.end(), in.hours(),
                in.note() != null ? in.note() : e.getNote()), s, counter.today(e.getSalonId()), now(e.getSalonId()));
        e.setStatus(AttendanceEntry.Status.CONFIRMED);
        e.setConfirmedByUserId(p.getUserId());
        e.setConfirmedByName(p.getFullName());
        e.setConfirmedAt(Instant.now());
        e.setRejectReason(null);
        entries.save(e);
        return entryJson(e, p);
    }

    public record ProgressInput(LocalDate startDate, Double transferHours, Long stageId, String programme) {}

    @Transactional
    public Map<String, Object> saveProgress(Long studentId, ProgressInput in) {
        UserPrincipal p = confirmer();
        User u = studentFor(p, studentId);
        Long salon = salonOf(u);
        StudentProgress sp = progressRepo.findById(u.getUserId()).orElseGet(() -> StudentProgress.builder().studentUserId(u.getUserId()).build());
        record Before(LocalDate startDate, int transfer, String programme, Long stage) {}
        Before before = new Before(sp.getStartDate(), sp.getTransferMinutes(), sp.getProgramme(), sp.getStageId());
        sp.setSalonId(salon);
        LocalDate today = counter.today(salon);
        if (in.startDate() != null) {
            if (in.startDate().isAfter(today.plusDays(90))) throw new IllegalArgumentException("The start date is too far ahead");
            sp.setStartDate(in.startDate());
        }
        if (in.transferHours() != null) {
            if (in.transferHours() < 0 || in.transferHours() > settings(salon).getRequiredHours()) {
                throw new IllegalArgumentException("Transfer hours must be 0 to " + settings(salon).getRequiredHours());
            }
            sp.setTransferMinutes((int) Math.round(in.transferHours() * 60));
        }
        if (in.programme() != null) {
            String pr = in.programme().trim().replaceAll("\\s+", " ");
            if (pr.length() > 80) throw new IllegalArgumentException("The programme is up to 80 characters");
            sp.setProgramme(pr.isEmpty() ? null : pr);
        }
        if (in.stageId() != null && !Objects.equals(in.stageId(), sp.getStageId())) {
            RoadmapStage st = stages(salon).stream().filter(x -> Objects.equals(x.getId(), in.stageId())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("That stage isn't on this school's roadmap"));
            sp.setStageId(st.getId());
            sp.setStageSince(today);
            sp.setStageSetByName(p.getFullName());
            notifier.inbox(u.getUserId(), "ROADMAP", "You moved to " + st.getName(), p.getFullName() + " moved you on your learning roadmap.", "hours");
        }
        List<String> said = new ArrayList<>();
        if (!Objects.equals(before.startDate(), sp.getStartDate())) said.add("Start date " + (sp.getStartDate() == null ? "cleared" : "set to " + sp.getStartDate()));
        if (before.transfer() != sp.getTransferMinutes()) said.add("Transfer hours set to " + Math.round(sp.getTransferMinutes() / 6.0) / 10.0);
        if (!Objects.equals(before.programme(), sp.getProgramme())) said.add(EnrolmentService.programmeWord(settings(salon)) + " " + (sp.getProgramme() == null ? "cleared" : "set to " + sp.getProgramme()));
        if (!Objects.equals(before.stage(), sp.getStageId())) {
            Long sid = sp.getStageId();
            said.add("Roadmap stage set to " + stages(salon).stream().filter(x -> Objects.equals(x.getId(), sid)).map(RoadmapStage::getName).findFirst().orElse("another stage"));
        }
        if (!said.isEmpty()) {
            try {
                audit.log(com.vela.entity.AuditOperationType.UPDATE, com.vela.entity.AuditCategory.USER_MANAGEMENT, "STUDENT_PROGRESS",
                        String.join(". ", said), p.getUserId(), p.getEmail(), p.getFullName(), p.getActiveRole() == null ? null : p.getActiveRole().name(),
                        "User", String.valueOf(u.getUserId()), u.getFullName(), null, null, true);
            } catch (RuntimeException ignored) {
                // The change is saved either way.
            }
        }
        sp.setUpdatedAt(Instant.now());
        progressRepo.save(sp);
        return studentDetail(u.getUserId());
    }

    // ------------------------------------------------------------------ the school overview (instructors, director)

    private List<User> studentsOf(Long salon, Long classId) {
        List<User> active = users.findBySalonIdAndRole(salon, Role.ROLE_STUDENT).stream().filter(User::isActive).toList();
        Map<Long, StudentProgress> prog = active.isEmpty() ? Map.of() : progressRepo.findByStudentUserIdIn(
                active.stream().map(User::getUserId).toList()).stream().collect(Collectors.toMap(StudentProgress::getStudentUserId, x -> x));
        // Current students only: past students (completed or withdrawn) and those still waiting are listed on Students.
        List<User> list = active.stream().filter(u -> EnrolmentService.statusOf(u, prog.get(u.getUserId())).current())
                .sorted(Comparator.comparing(u -> Optional.ofNullable(u.getFullName()).orElse(""), String.CASE_INSENSITIVE_ORDER))
                .toList();
        if (classId == null) return list;
        Set<Long> in = members.findByClassId(classId).stream().map(StudentClassMember::getStudentUserId).collect(Collectors.toSet());
        return list.stream().filter(u -> in.contains(u.getUserId())).toList();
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

    /** One row per student: hours, stage, waiting entries and the biggest service gap. */
    record Row(User user, List<String> classes, Hours hours, String stage, int pending, LocalDate lastDay,
               List<Map<String, Object>> gaps, Map<String, Integer> serviceCounts) {}

    List<Row> rows(Long salon, Long classId) {
        SchoolSettings s = settings(salon);
        LocalDate today = counter.today(salon);
        List<User> list = studentsOf(salon, classId);
        Set<Long> ids = list.stream().map(User::getUserId).collect(Collectors.toSet());
        // Only this school's hours and services: a student who moved here keeps their old school's rows there.
        Map<Long, List<AttendanceEntry>> att = ids.isEmpty() ? Map.of()
                : entries.findByStudentUserIdIn(ids).stream().filter(e -> e.getSalonId() == null || salon.equals(e.getSalonId()))
                .collect(Collectors.groupingBy(AttendanceEntry::getStudentUserId));
        Map<Long, StudentProgress> prog = ids.isEmpty() ? Map.of()
                : progressRepo.findByStudentUserIdIn(ids).stream().collect(Collectors.toMap(StudentProgress::getStudentUserId, x -> x));
        Map<Long, List<ServiceLog>> logs = ids.isEmpty() ? Map.of()
                : serviceLogs.findByStudentUserIdIn(ids).stream().filter(l -> l.getSalonId() == null || salon.equals(l.getSalonId()))
                .collect(Collectors.groupingBy(ServiceLog::getStudentUserId));
        List<RoadmapStage> stageList = stages(salon);
        Map<Long, String> stageName = stageList.stream().collect(Collectors.toMap(RoadmapStage::getId, RoadmapStage::getName));
        String first = stageList.isEmpty() ? null : stageList.get(0).getName();
        Map<Long, List<String>> cls = classNames(salon);
        List<Row> out = new ArrayList<>();
        for (User u : list) {
            List<AttendanceEntry> a = att.getOrDefault(u.getUserId(), List.of());
            StudentProgress sp = prog.get(u.getUserId());
            Hours h = hoursOf(s, sp, a, today);
            String stage = sp != null && sp.getStageId() != null ? stageName.getOrDefault(sp.getStageId(), first) : first;
            int pending = (int) a.stream().filter(e -> e.getStatus() == AttendanceEntry.Status.PENDING).count();
            LocalDate last = a.stream().filter(e -> e.getStatus() != AttendanceEntry.Status.REJECTED).map(AttendanceEntry::getDay)
                    .max(Comparator.naturalOrder()).orElse(null);
            List<ServiceLog> sl = logs.getOrDefault(u.getUserId(), List.of());
            Map<String, Integer> counts = new HashMap<>();
            for (ServiceLog l : sl) {
                if (l.getStatus() == ServiceLog.Status.CONFIRMED) counts.merge(key(l.getService()), l.getQuantity() == null ? 1 : l.getQuantity(), Integer::sum);
            }
            out.add(new Row(u, cls.getOrDefault(u.getUserId(), List.of()), h, stage, pending, last,
                    gaps(salon, sl, h.projected(), today), counts));
        }
        return out;
    }

    @Transactional
    public Map<String, Object> overview(Long salonId, Long classId) {
        UserPrincipal p = viewer();
        Long salon = salonOf(p, salonId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", salon);
        m.put("today", counter.today(salon));
        m.put("settings", settingsJson(settings(salon)));
        m.put("classes", classes.findBySalonIdOrderByNameAsc(salon).stream()
                .map(c -> Map.<String, Object>of("id", c.getId(), "name", c.getName())).toList());
        m.put("classId", classId);
        m.put("stages", stages(salon).stream().map(SchoolService::stageJson).toList());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Row r : scope.filter(p, salon, rows(salon, classId), x -> x.user().getUserId())) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("userId", r.user().getUserId());
            x.put("fullName", r.user().getFullName());
            x.put("classes", r.classes());
            x.put("hours", hoursJson(r.hours()));
            x.put("stage", r.stage());
            x.put("pending", r.pending());
            x.put("lastDay", r.lastDay());
            x.put("topGap", r.gaps().isEmpty() ? null : r.gaps().get(0).get("message"));
            rows.add(x);
        }
        m.put("students", rows);
        boolean canConfirm = AccessRules.isAdmin(p) || AccessRules.can(p, Permission.ATTENDANCE_CONFIRM);
        m.put("pendingCount", canConfirm ? entries.findBySalonIdAndStatusInOrderByDayAscIdAsc(salon, List.of(AttendanceEntry.Status.PENDING)).stream()
                .filter(e -> e.getPlacementId() == null).count() : 0);
        m.put("canConfirm", canConfirm);
        m.put("canSettings", AccessRules.isAdmin(p) || AccessRules.can(p, Permission.ANALYTICS_VIEW));
        return m;
    }

    // ------------------------------------------------------------------ automatic clock-out

    /** Students who forget to clock out are clocked out at the daily limit or at the end of the day. */
    @Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
    @Transactional
    public void autoClockOut() {
        try {
            for (AttendanceEntry e : entries.findByStatus(AttendanceEntry.Status.OPEN)) {
                SchoolSettings s = settings(e.getSalonId());
                LocalDateTime now = now(e.getSalonId());
                LocalDateTime limit = e.getStartAt().plusHours(s.getMaxHoursPerDay());
                boolean pastLimit = !now.isBefore(limit);
                boolean nextDay = now.toLocalDate().isAfter(e.getDay());
                if (!pastLimit && !nextDay) continue;
                if (close(e, pastLimit ? limit : e.getDay().atTime(23, 59), s, true)) {
                    notifier.inbox(e.getStudentUserId(), "ATTENDANCE", "You were clocked out automatically",
                            "You were still clocked in on " + e.getDay() + ". Your instructor will check the hours.", "hours");
                }
            }
        } catch (RuntimeException ex) {
            log.warn("Automatic clock-out failed: {}", ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ export (Excel / CSV)

    public record ExportInput(String kind, Long classId, LocalDate from, LocalDate to) {}

    /** Checks who may export and returns the school. */
    public Long exportSalon(Long salonId) {
        UserPrincipal p = viewer();
        Long salon = salonOf(p, salonId);
        // An export lists every student, so it isn't offered to instructors limited to their own students.
        if (scope.limited(p, salon)) throw new AccessDeniedException("Exports include every student. Ask your School Director for one.");
        return salon;
    }

    static String csv(List<List<Object>> rows) {
        StringBuilder b = new StringBuilder("﻿");
        for (List<Object> r : rows) {
            StringJoiner j = new StringJoiner(",");
            for (Object o : r) {
                String v = o == null ? "" : String.valueOf(o);
                // Excel must not run a cell as a formula.
                if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0 && !v.matches("-?\\d+(\\.\\d+)?")) v = "'" + v;
                j.add("\"" + v.replace("\"", "\"\"") + "\"");
            }
            b.append(j).append("\r\n");
        }
        return b.toString();
    }

    @Transactional
    public String exportCsv(Long salon, String kind, Long classId, LocalDate from, LocalDate to) {
        LocalDate today = counter.today(salon);
        LocalDate f = from != null ? from : today.minusDays(29), t = to != null ? to : today;
        if (t.isBefore(f)) throw new IllegalArgumentException("The end date is before the start date");
        if (ChronoUnit.DAYS.between(f, t) > 400) throw new IllegalArgumentException("Export up to 400 days at a time");
        List<List<Object>> out = new ArrayList<>();
        switch (kind == null ? "" : kind) {
            case "students" -> {
                List<PracticeActivity> acts = activities.findBySalonIdOrderBySortOrderAscIdAsc(salon);
                List<String> svc = acts.isEmpty() ? AcademyService.DEFAULT_ACTIVITIES : acts.stream().map(PracticeActivity::getName).toList();
                List<Object> head = new ArrayList<>(List.of("Student", "Email", "Classes", "Roadmap stage", "Required hours", "Hours done",
                        "Transfer hours", "Hours waiting", "Hours left", "Hours a week", "Projected graduation", "Graduation at planned hours",
                        "Days attended (last 30)"));
                head.addAll(svc);
                head.add("Top gap");
                out.add(head);
                for (Row r : rows(salon, classId)) {
                    Hours h = r.hours();
                    List<Object> row = new ArrayList<>(List.of(r.user().getFullName(), r.user().getEmail(), String.join("; ", r.classes()),
                            r.stage() == null ? "" : r.stage(), h.requiredHours(), h1(h.totalMin()), h1(h.transferMin()), h1(h.pendingMin()),
                            h1(h.remainingMin()), Math.round(h.weeklyHours() * 10) / 10.0,
                            h.projected() == null ? "Finished" : h.projected().toString(),
                            h.planned() == null ? "Finished" : h.planned().toString(), h.daysLast30()));
                    for (String n : svc) row.add(r.serviceCounts().getOrDefault(key(n), 0));
                    row.add(r.gaps().isEmpty() ? "" : r.gaps().get(0).get("message"));
                    out.add(row);
                }
            }
            case "attendance" -> {
                Set<Long> ids = studentsOf(salon, classId).stream().map(User::getUserId).collect(Collectors.toSet());
                out.add(List.of("Date", "Student", "In", "Out", "Hours", "Type", "Status", "Confirmed by", "Note", "Not counted because"));
                for (AttendanceEntry e : entries.findBySalonIdAndDayBetweenOrderByDayAscStudentNameAsc(salon, f, t)) {
                    if (!ids.contains(e.getStudentUserId())) continue;
                    out.add(List.of(e.getDay().toString(), nz(e.getStudentName()), e.getStartAt() == null ? "" : e.getStartAt().format(HM),
                            e.getEndAt() == null ? "" : e.getEndAt().format(HM), h1(e.getMinutes()), typeText(e.getSource()),
                            statusText(e.getStatus()), nz(e.getConfirmedByName()), nz(e.getNote()),
                            e.getStatus() == AttendanceEntry.Status.REJECTED ? nz(e.getRejectReason()) : ""));
                }
            }
            case "services" -> {
                Map<Long, User> byId = studentsOf(salon, classId).stream().collect(Collectors.toMap(User::getUserId, u -> u));
                out.add(List.of("Date", "Student", "Service", "Where", "Count", "Status", "From", "Confirmed by", "Note"));
                List<ServiceLog> logs = byId.isEmpty() ? List.of() : serviceLogs.findByStudentUserIdIn(byId.keySet());
                logs.stream().filter(l -> l.getPerformedOn() != null && !l.getPerformedOn().isBefore(f) && !l.getPerformedOn().isAfter(t))
                        .sorted(Comparator.comparing(ServiceLog::getPerformedOn).thenComparing(l -> nz(l.getStudentName())))
                        .forEach(l -> out.add(List.of(l.getPerformedOn().toString(), nz(l.getStudentName()), nz(l.getService()),
                                l.getSetting() == null ? "" : cap(l.getSetting().name()), l.getQuantity() == null ? 1 : l.getQuantity(),
                                l.getStatus() == null ? "" : cap(l.getStatus().name()), l.getSource() == null ? "" : cap(l.getSource().name()),
                                nz(l.getConfirmedByName()), nz(l.getNote()))));
            }
            default -> throw new IllegalArgumentException("Export students, attendance or services");
        }
        return csv(out);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String cap(String s) {
        return s.charAt(0) + s.substring(1).toLowerCase(Locale.ROOT);
    }

    private static String typeText(AttendanceEntry.Source s) {
        return switch (s) {
            case CLOCK -> "Clock-in";
            case SCHEDULE -> "Class day";
            case MISSED -> "Missed day added";
            case STAFF -> "Added by staff";
        };
    }

    private static String statusText(AttendanceEntry.Status s) {
        return switch (s) {
            case OPEN -> "Clocked in";
            case PENDING -> "Waiting";
            case CONFIRMED -> "Confirmed";
            case REJECTED -> "Not counted";
        };
    }
}
