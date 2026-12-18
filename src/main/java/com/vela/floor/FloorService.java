package com.vela.floor;

import tools.jackson.databind.json.JsonMapper;
import com.vela.academy.PracticeSubmission;
import com.vela.academy.PracticeSubmissionRepository;
import com.vela.academy.ServiceLog;
import com.vela.academy.ServiceLogRepository;
import com.vela.entity.ConsultationRecord;
import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.leave.StudentMentor;
import com.vela.leave.StudentMentorRepository;
import com.vela.notify.Notifier;
import com.vela.repository.ConsultationRecordRepository;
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

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * The clinic floor:
 * <ul>
 *   <li><b>Help requests</b>: a student or stylist asks for help from their station. It goes to everyone in
 *       the salon who may answer help requests (the instructor at a school; the manager and any senior
 *       stylist given that permission at a salon) and to a student's own mentor. The sender sees when
 *       someone has seen it and is on the way.</li>
 *   <li><b>Timers</b>: countdowns like "Colour check" with an optional reminder a few minutes before.
 *       Anyone on the floor can set their own; people who run the floor can set them for others.</li>
 *   <li><b>Floor dashboard</b>: help requests, every running timer and the approvals waiting, on one screen.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FloorService {

    /** Help requests and timers older than this drop off the floor (a day's shift). */
    static final Duration WINDOW = Duration.ofHours(14);
    static final int MAX_MINUTES = 600;
    static final int MAX_TIMERS = 20;
    static final Set<HelpRequest.Status> ACTIVE = EnumSet.of(HelpRequest.Status.OPEN, HelpRequest.Status.SEEN, HelpRequest.Status.ON_THE_WAY);
    static final Set<FloorTimer.Status> SHOWN = EnumSet.of(FloorTimer.Status.RUNNING, FloorTimer.Status.PAUSED, FloorTimer.Status.RANG);

    private final HelpRequestRepository help;
    private final FloorTimerRepository timers;
    private final UserRepository users;
    private final AccessRules access;
    private final PermissionResolver permissions;
    private final StudentMentorRepository mentors;
    private final Notifier notifier;
    private final ConsultationRecordRepository consultations;
    private final PracticeSubmissionRepository practice;
    private final ServiceLogRepository logs;
    private final JsonMapper json = JsonMapper.builder().build();

    public record HelpInput(String station, String need, String note, Boolean urgent) {}

    public record TimerInput(String label, Integer minutes, Integer seconds, String station, Integer warnMinutes, Long forUserId) {}

    // ------------------------------------------------------------------ access

    /** Someone working on the floor: a student, stylist or manager of a salon. */
    private UserPrincipal onFloor() {
        UserPrincipal p = access.current();
        if (p.getSalonId() == null || !(AccessRules.has(p, Role.ROLE_STUDENT) || AccessRules.has(p, Role.ROLE_STYLIST)
                || AccessRules.has(p, Role.ROLE_MANAGER))) {
            throw new AccessDeniedException("Help requests and timers are for salon and school staff");
        }
        return p;
    }

    private static boolean leads(UserPrincipal p) {
        return AccessRules.isAdmin(p) || AccessRules.can(p, Permission.FLOOR_HELP);
    }

    private UserPrincipal lead() {
        UserPrincipal p = access.current();
        if (leads(p)) return p;
        throw new AccessDeniedException("Your role doesn't include answering help requests");
    }

    private static boolean sameSalon(UserPrincipal p, Long salonId) {
        return AccessRules.isAdmin(p) || Objects.equals(p.getSalonId(), salonId);
    }

    private Set<Long> mentorsOf(Long studentId) {
        Set<Long> out = new HashSet<>();
        for (StudentMentor m : mentors.findByStudentUserId(studentId)) out.add(m.getMentorUserId());
        return out;
    }

    // ------------------------------------------------------------------ help requests

    @Transactional
    public Map<String, Object> ask(HelpInput in) {
        UserPrincipal p = onFloor();
        if (!AccessRules.has(p, Role.ROLE_STUDENT) && !AccessRules.has(p, Role.ROLE_STYLIST)) {
            throw new AccessDeniedException("Help requests are sent by students and stylists");
        }
        if (in == null) throw new IllegalArgumentException("Say what you need help with");
        HelpRequest.Need need = parseNeed(in.need());
        String note = trim(in.note(), 200, "The note");
        if (need == HelpRequest.Need.OTHER && note == null) throw new IllegalArgumentException("Add a short note when you pick Other");
        String station = trim(in.station(), 20, "The station");
        Instant now = Instant.now();
        for (HelpRequest r : help.findTop5ByRequesterUserIdOrderByCreatedAtDesc(p.getUserId()).stream().filter(r -> com.vela.school.EnrolmentService.atSalon(r.getSalonId(), p.getSalonId())).toList()) {
            if (r.active() && r.getCreatedAt().isAfter(now.minus(WINDOW))) {
                throw new IllegalArgumentException("You already have a help request open. Cancel it before sending another.");
            }
        }
        HelpRequest r = help.save(HelpRequest.builder()
                .salonId(p.getSalonId()).requesterUserId(p.getUserId()).requesterName(p.getFullName())
                .requesterRole(AccessRules.has(p, Role.ROLE_STUDENT) ? "STUDENT" : "STYLIST")
                .station(station).need(need).note(note).urgent(Boolean.TRUE.equals(in.urgent()))
                .status(HelpRequest.Status.OPEN).createdAt(now).build());
        String title = (r.isUrgent() ? "Urgent: " : "") + p.getFullName() + " needs help";
        String body = needLabel(need) + (station != null ? " at station " + station : "") + (note != null ? ". " + note : "");
        for (Long uid : helpersFor(r)) notifier.inbox(uid, "HELP", title, body, "floor");
        return helpView(r, p);
    }

    /** Who is told about a help request: people who answer help requests, plus a student's mentors. */
    private Set<Long> helpersFor(HelpRequest r) {
        Set<Long> out = new LinkedHashSet<>();
        for (User u : permissions.staffWith(r.getSalonId(), Permission.FLOOR_HELP)) out.add(u.getUserId());
        if ("STUDENT".equals(r.getRequesterRole())) out.addAll(mentorsOf(r.getRequesterUserId()));
        out.remove(r.getRequesterUserId());
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> myHelp() {
        UserPrincipal p = onFloor();
        Instant since = Instant.now().minus(WINDOW);
        List<HelpRequest> recent = help.findTop5ByRequesterUserIdOrderByCreatedAtDesc(p.getUserId()).stream().filter(r -> com.vela.school.EnrolmentService.atSalon(r.getSalonId(), p.getSalonId())).toList();
        HelpRequest active = recent.stream().filter(r -> r.active() && r.getCreatedAt().isAfter(since)).findFirst().orElse(null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("active", active == null ? null : helpView(active, p));
        m.put("recent", recent.stream().filter(r -> r != active).map(r -> helpView(r, p)).toList());
        m.put("lastStation", recent.stream().map(HelpRequest::getStation).filter(Objects::nonNull).findFirst().orElse(null));
        m.put("canAsk", AccessRules.has(p, Role.ROLE_STUDENT) || AccessRules.has(p, Role.ROLE_STYLIST));
        m.put("needs", needOptions());
        return m;
    }

    @Transactional
    public Map<String, Object> cancel(Long id) {
        UserPrincipal p = access.current();
        HelpRequest r = help.findById(id == null ? -1L : id).orElseThrow(() -> new IllegalArgumentException("Help request not found"));
        if (!Objects.equals(r.getRequesterUserId(), p.getUserId())) throw new AccessDeniedException("Only the person who asked can cancel it");
        if (r.active()) {
            r.setStatus(HelpRequest.Status.CANCELLED);
            r.setClosedAt(Instant.now());
            help.save(r);
        }
        return helpView(r, p);
    }

    /** seen, on-the-way or done, by someone who may answer it. */
    @Transactional
    public Map<String, Object> respond(Long id, String action) {
        UserPrincipal p = access.current();
        HelpRequest r = help.findById(id == null ? -1L : id).orElseThrow(() -> new IllegalArgumentException("Help request not found"));
        boolean mentor = "STUDENT".equals(r.getRequesterRole()) && mentorsOf(r.getRequesterUserId()).contains(p.getUserId());
        if (!(mentor || (leads(p) && sameSalon(p, r.getSalonId())))) {
            throw new AccessDeniedException("Your role doesn't include answering this help request");
        }
        if (Objects.equals(r.getRequesterUserId(), p.getUserId())) throw new IllegalArgumentException("You can't answer your own help request");
        if (!r.active()) {
            throw new IllegalArgumentException(r.getStatus() == HelpRequest.Status.CANCELLED
                    ? r.getRequesterName() + " cancelled this request" : "This request is already closed");
        }
        Instant now = Instant.now();
        String a = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        switch (a) {
            case "seen" -> {
                if (r.getStatus() == HelpRequest.Status.OPEN) {
                    r.setStatus(HelpRequest.Status.SEEN);
                    r.setSeenAt(now);
                    take(r, p);
                    notifier.inbox(r.getRequesterUserId(), "HELP", p.getFullName() + " saw your help request",
                            "They'll come to you as soon as they can.", "help");
                }
            }
            case "on-the-way" -> {
                if (r.getStatus() != HelpRequest.Status.ON_THE_WAY || !Objects.equals(r.getResponderUserId(), p.getUserId())) {
                    if (r.getSeenAt() == null) r.setSeenAt(now);
                    r.setStatus(HelpRequest.Status.ON_THE_WAY);
                    r.setOnWayAt(now);
                    take(r, p);
                    notifier.inbox(r.getRequesterUserId(), "HELP", p.getFullName() + " is on the way",
                            "Help is coming to " + (r.getStation() != null ? "station " + r.getStation() : "you") + ".", "help");
                }
            }
            case "done" -> {
                if (r.getSeenAt() == null) r.setSeenAt(now);
                r.setStatus(HelpRequest.Status.DONE);
                r.setClosedAt(now);
                take(r, p);
            }
            default -> throw new IllegalArgumentException("Unknown step: use seen, on-the-way or done");
        }
        help.save(r);
        return helpView(r, p);
    }

    private static void take(HelpRequest r, UserPrincipal p) {
        r.setResponderUserId(p.getUserId());
        r.setResponderName(p.getFullName());
    }

    private List<HelpRequest> activeHelp(Long salon) {
        Instant since = Instant.now().minus(WINDOW);
        List<HelpRequest> rows = new ArrayList<>(salon == null
                ? help.findByStatusInAndCreatedAtAfterOrderByCreatedAtAsc(ACTIVE, since)
                : help.findBySalonIdAndStatusInAndCreatedAtAfterOrderByCreatedAtAsc(salon, ACTIVE, since));
        rows.sort(Comparator.comparing((HelpRequest r) -> !r.isUrgent()).thenComparing(HelpRequest::getCreatedAt));
        return rows;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> openHelp(Long salonId) {
        UserPrincipal p = lead();
        Long salon = salonFor(p, salonId);
        return activeHelp(salon).stream().map(r -> helpView(r, p)).toList();
    }

    private Map<String, Object> helpView(HelpRequest r, UserPrincipal viewer) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("requesterUserId", r.getRequesterUserId());
        m.put("requesterName", r.getRequesterName());
        m.put("requesterRole", r.getRequesterRole());
        m.put("station", r.getStation());
        m.put("need", r.getNeed().name());
        m.put("needLabel", needLabel(r.getNeed()));
        m.put("note", r.getNote());
        m.put("urgent", r.isUrgent());
        m.put("status", r.getStatus().name());
        m.put("responderName", r.getResponderName());
        m.put("mine", Objects.equals(r.getRequesterUserId(), viewer.getUserId()));
        m.put("createdAt", r.getCreatedAt());
        m.put("seenAt", r.getSeenAt());
        m.put("onWayAt", r.getOnWayAt());
        m.put("closedAt", r.getClosedAt());
        m.put("waitingSeconds", Math.max(0, Duration.between(r.getCreatedAt(), r.getClosedAt() != null ? r.getClosedAt() : Instant.now()).getSeconds()));
        return m;
    }

    static HelpRequest.Need parseNeed(String s) {
        if (s == null || s.isBlank()) throw new IllegalArgumentException("Pick what you need help with");
        try {
            return HelpRequest.Need.valueOf(s.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_'));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Pick second opinion, technique, client help or other");
        }
    }

    static String needLabel(HelpRequest.Need n) {
        return switch (n) {
            case SECOND_OPINION -> "Second opinion";
            case TECHNIQUE -> "Technique help";
            case CLIENT_HELP -> "Help with a client";
            case OTHER -> "Other";
        };
    }

    private static List<Map<String, String>> needOptions() {
        List<Map<String, String>> out = new ArrayList<>();
        for (HelpRequest.Need n : HelpRequest.Need.values()) out.add(Map.of("value", n.name(), "label", needLabel(n)));
        return out;
    }

    // ------------------------------------------------------------------ timers

    @Transactional
    public Map<String, Object> createTimer(TimerInput in) {
        UserPrincipal p = onFloor();
        if (in == null) throw new IllegalArgumentException("Give the timer a name and a length");
        String label = trim(in.label(), 60, "The timer name");
        if (label == null) throw new IllegalArgumentException("Give the timer a name, like Colour check");
        int seconds;
        if (in.seconds() != null) {
            seconds = in.seconds();
            if (seconds < 10 || seconds > MAX_MINUTES * 60) throw new IllegalArgumentException("A timer runs from 10 seconds to 10 hours");
        } else {
            int minutes = in.minutes() == null ? 0 : in.minutes();
            if (minutes < 1 || minutes > MAX_MINUTES) throw new IllegalArgumentException("Set between 1 and " + MAX_MINUTES + " minutes");
            seconds = minutes * 60;
        }
        int warn = in.warnMinutes() == null ? 0 : in.warnMinutes();
        if (warn < 0 || warn > 60) throw new IllegalArgumentException("The reminder can be up to 60 minutes before");
        if (warn * 60 >= seconds) warn = 0;

        User owner;
        if (in.forUserId() == null || Objects.equals(in.forUserId(), p.getUserId())) {
            owner = users.findById(p.getUserId()).orElseThrow();
        } else {
            if (!leads(p)) throw new AccessDeniedException("Your role doesn't include setting timers for others");
            owner = users.findById(in.forUserId()).orElseThrow(() -> new IllegalArgumentException("Person not found"));
            Long ownerSalon = owner.getSalon() != null ? owner.getSalon().getSalonId() : null;
            if (!Objects.equals(ownerSalon, p.getSalonId()) || !owner.isActive()
                    || !(owner.hasRole(Role.ROLE_STUDENT) || owner.hasRole(Role.ROLE_STYLIST))) {
                throw new IllegalArgumentException("You can set timers only for students and stylists of your salon");
            }
        }
        if (timers.findByOwnerUserIdAndStatusIn(owner.getUserId(), EnumSet.of(FloorTimer.Status.RUNNING, FloorTimer.Status.PAUSED)).size() >= MAX_TIMERS) {
            throw new IllegalArgumentException(owner.getFullName() + " already has " + MAX_TIMERS + " timers running");
        }
        Instant now = Instant.now();
        FloorTimer t = timers.save(FloorTimer.builder()
                .salonId(p.getSalonId()).ownerUserId(owner.getUserId()).ownerName(owner.getFullName())
                .createdByUserId(p.getUserId()).createdByName(p.getFullName())
                .label(label).station(trim(in.station(), 20, "The station"))
                .durationSeconds(seconds).endsAt(now.plusSeconds(seconds)).warnMinutes(warn)
                .status(FloorTimer.Status.RUNNING).createdAt(now).build());
        if (!owner.getUserId().equals(p.getUserId())) {
            notifier.inbox(owner.getUserId(), "TIMER", p.getFullName() + " set a timer for you",
                    label + ": " + lengthText(seconds) + (warn > 0 ? ", reminder " + warn + " min before" : "") + ".", "timers");
        }
        return timerView(t, p);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> myTimers() {
        UserPrincipal p = onFloor();
        Instant since = Instant.now().minus(WINDOW);
        Map<Long, FloorTimer> all = new LinkedHashMap<>();
        for (FloorTimer t : timers.findByOwnerUserIdAndStatusIn(p.getUserId(), SHOWN)) all.put(t.getId(), t);
        for (FloorTimer t : timers.findByCreatedByUserIdAndStatusIn(p.getUserId(), SHOWN)) all.put(t.getId(), t);
        return all.values().stream().filter(t -> t.getCreatedAt().isAfter(since))
                .sorted(TIMER_ORDER).map(t -> timerView(t, p)).toList();
    }

    /** Time up first, then the soonest to end, then paused ones. */
    static final Comparator<FloorTimer> TIMER_ORDER = Comparator
            .comparingInt((FloorTimer t) -> switch (t.getStatus()) { case RANG -> 0; case RUNNING -> 1; default -> 2; })
            .thenComparingLong(t -> remaining(t, Instant.now()));

    private FloorTimer timerFor(UserPrincipal p, Long id) {
        FloorTimer t = timers.findById(id == null ? -1L : id).orElseThrow(() -> new IllegalArgumentException("Timer not found"));
        if (!mayChange(p, t)) throw new AccessDeniedException("You can't change this timer");
        if (t.getStatus() == FloorTimer.Status.CLEARED) throw new IllegalArgumentException("This timer was cleared");
        return t;
    }

    private static boolean mayChange(UserPrincipal p, FloorTimer t) {
        return Objects.equals(t.getOwnerUserId(), p.getUserId()) || Objects.equals(t.getCreatedByUserId(), p.getUserId())
                || (leads(p) && sameSalon(p, t.getSalonId()));
    }

    /** Adds (or with a negative number takes off) minutes. On a timer whose time is up, adding starts it again. */
    @Transactional
    public Map<String, Object> adjust(Long id, Integer minutes) {
        UserPrincipal p = access.current();
        FloorTimer t = timerFor(p, id);
        int m = minutes == null ? 0 : minutes;
        if (m == 0 || Math.abs(m) > MAX_MINUTES) throw new IllegalArgumentException("Add or take off between 1 and " + MAX_MINUTES + " minutes");
        Instant now = Instant.now();
        int delta = m * 60;
        boolean wasRang = t.getStatus() == FloorTimer.Status.RANG;
        switch (t.getStatus()) {
            case RUNNING -> {
                Instant ends = t.getEndsAt().plusSeconds(delta);
                long cap = (long) MAX_MINUTES * 60;
                if (Duration.between(now, ends).getSeconds() > cap) ends = now.plusSeconds(cap);
                t.setEndsAt(ends.isBefore(now) ? now : ends);
            }
            case PAUSED -> {
                int left = Math.min(MAX_MINUTES * 60, Math.max(0, (t.getRemainingSeconds() == null ? 0 : t.getRemainingSeconds()) + delta));
                t.setRemainingSeconds(left);
                if (left == 0) ring(t, now);
            }
            case RANG -> {
                if (m < 0) throw new IllegalArgumentException("Time is already up. Add minutes to start it again.");
                t.setStatus(FloorTimer.Status.RUNNING);
                t.setEndsAt(now.plusSeconds(delta));
                t.setRangAt(null);
                t.setWarnSent(true); // a short top-up doesn't need its own early reminder
            }
            default -> { }
        }
        t.setDurationSeconds(Math.max(10, t.getDurationSeconds() + delta));
        if (!wasRang && t.getStatus() != FloorTimer.Status.RANG && t.getWarnMinutes() > 0) {
            // The reminder point moved ahead again: remind before the new end.
            if (remaining(t, now) > t.getWarnMinutes() * 60L) t.setWarnSent(false);
        }
        timers.save(t);
        return timerView(t, p);
    }

    @Transactional
    public Map<String, Object> pause(Long id) {
        UserPrincipal p = access.current();
        FloorTimer t = timerFor(p, id);
        if (t.getStatus() == FloorTimer.Status.RUNNING) {
            t.setRemainingSeconds((int) Math.max(1, remaining(t, Instant.now())));
            t.setEndsAt(null);
            t.setStatus(FloorTimer.Status.PAUSED);
            timers.save(t);
        }
        return timerView(t, p);
    }

    @Transactional
    public Map<String, Object> resume(Long id) {
        UserPrincipal p = access.current();
        FloorTimer t = timerFor(p, id);
        if (t.getStatus() == FloorTimer.Status.PAUSED) {
            int left = t.getRemainingSeconds() == null ? 0 : t.getRemainingSeconds();
            t.setEndsAt(Instant.now().plusSeconds(Math.max(1, left)));
            t.setRemainingSeconds(null);
            t.setStatus(FloorTimer.Status.RUNNING);
            timers.save(t);
        }
        return timerView(t, p);
    }

    /** Starts again from its full length. */
    @Transactional
    public Map<String, Object> restart(Long id) {
        UserPrincipal p = access.current();
        FloorTimer t = timerFor(p, id);
        t.setStatus(FloorTimer.Status.RUNNING);
        t.setEndsAt(Instant.now().plusSeconds(t.getDurationSeconds()));
        t.setRemainingSeconds(null);
        t.setRangAt(null);
        t.setWarnSent(t.getWarnMinutes() == 0 || t.getWarnMinutes() * 60 >= t.getDurationSeconds());
        timers.save(t);
        return timerView(t, p);
    }

    @Transactional
    public void clear(Long id) {
        UserPrincipal p = access.current();
        FloorTimer t = timers.findById(id == null ? -1L : id).orElseThrow(() -> new IllegalArgumentException("Timer not found"));
        if (!mayChange(p, t)) throw new AccessDeniedException("You can't change this timer");
        t.setStatus(FloorTimer.Status.CLEARED);
        timers.save(t);
    }

    static long remaining(FloorTimer t, Instant now) {
        return switch (t.getStatus()) {
            case RUNNING -> t.getEndsAt() == null ? 0 : Math.max(0, Duration.between(now, t.getEndsAt()).getSeconds());
            case PAUSED -> t.getRemainingSeconds() == null ? 0 : t.getRemainingSeconds();
            default -> 0;
        };
    }

    private Map<String, Object> timerView(FloorTimer t, UserPrincipal viewer) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("label", t.getLabel());
        m.put("station", t.getStation());
        m.put("ownerUserId", t.getOwnerUserId());
        m.put("ownerName", t.getOwnerName());
        m.put("createdByName", t.getCreatedByName());
        m.put("mine", Objects.equals(t.getOwnerUserId(), viewer.getUserId()));
        m.put("setByOther", !Objects.equals(t.getCreatedByUserId(), t.getOwnerUserId()));
        m.put("status", t.getStatus().name());
        m.put("durationSeconds", t.getDurationSeconds());
        m.put("remainingSeconds", remaining(t, Instant.now()));
        m.put("endsAt", t.getEndsAt());
        m.put("warnMinutes", t.getWarnMinutes());
        m.put("rangAt", t.getRangAt());
        m.put("createdAt", t.getCreatedAt());
        m.put("canChange", mayChange(viewer, t));
        return m;
    }

    private void ring(FloorTimer t, Instant now) {
        t.setStatus(FloorTimer.Status.RANG);
        t.setRangAt(now);
        t.setEndsAt(null);
        t.setRemainingSeconds(null);
        String where = t.getStation() != null ? " (station " + t.getStation() + ")" : "";
        notifier.inbox(t.getOwnerUserId(), "TIMER", "Time's up: " + t.getLabel(), t.getLabel() + where + " is due now.", "timers");
        if (!Objects.equals(t.getCreatedByUserId(), t.getOwnerUserId())) {
            notifier.inbox(t.getCreatedByUserId(), "TIMER", "Time's up for " + t.getOwnerName(),
                    t.getOwnerName() + "'s timer " + t.getLabel() + where + " is due now.", "floor");
        }
    }

    /** Sends early reminders and rings timers whose time is up. */
    @Scheduled(fixedDelay = 10_000, initialDelay = 20_000)
    @Transactional
    public void tick() {
        try {
            Instant now = Instant.now();
            for (FloorTimer t : timers.findByStatusAndWarnMinutesGreaterThanAndWarnSentFalse(FloorTimer.Status.RUNNING, 0)) {
                if (t.getEndsAt() == null) continue;
                long left = Duration.between(now, t.getEndsAt()).getSeconds();
                if (left > 0 && left <= t.getWarnMinutes() * 60L) {
                    t.setWarnSent(true);
                    timers.save(t);
                    long mins = Math.max(1, (left + 30) / 60);
                    String where = t.getStation() != null ? " (station " + t.getStation() + ")" : "";
                    notifier.inbox(t.getOwnerUserId(), "TIMER", t.getLabel() + " in " + mins + " min",
                            "Reminder: " + t.getLabel() + where + " in about " + mins + " minute" + (mins == 1 ? "" : "s") + ".", "timers");
                }
            }
            for (FloorTimer t : timers.findByStatusAndEndsAtLessThanEqual(FloorTimer.Status.RUNNING, now)) {
                t.setWarnSent(true);
                ring(t, now);
                timers.save(t);
            }
        } catch (RuntimeException e) {
            log.warn("Floor timer check failed: {}", e.getMessage());
        }
    }

    // ------------------------------------------------------------------ floor dashboard

    @Transactional(readOnly = true)
    public Map<String, Object> dashboard(Long salonId) {
        UserPrincipal p = lead();
        Long salon = salonFor(p, salonId);
        Instant since = Instant.now().minus(WINDOW);

        List<Map<String, Object>> helpRows = activeHelp(salon).stream().map(r -> helpView(r, p)).toList();
        List<Map<String, Object>> timerRows = timers.findBySalonIdAndStatusInAndCreatedAtAfterOrderByCreatedAtAsc(salon, SHOWN, since)
                .stream().sorted(TIMER_ORDER).map(t -> timerView(t, p)).toList();

        boolean approve = AccessRules.isAdmin(p) || AccessRules.can(p, Permission.CONSULT_APPROVE);
        boolean grade = AccessRules.isAdmin(p) || AccessRules.can(p, Permission.PRACTICE_GRADE);
        List<Map<String, Object>> consults = new ArrayList<>();
        if (approve) {
            for (ConsultationRecord r : consultations.findBySupervisionStatusAndSalonIdOrderBySupervisionRequestedAtAsc("REQUESTED", salon)) {
                Map<String, Object> c = payload(r.getPayload());
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", r.getId());
                m.put("clientName", c.get("clientName"));
                m.put("service", c.get("service"));
                m.put("requestedByName", r.getSupervisionRequestedByName());
                m.put("requestedAt", r.getSupervisionRequestedAt());
                consults.add(m);
            }
        }
        List<Map<String, Object>> toGrade = new ArrayList<>();
        int servicesToConfirm = 0;
        if (grade) {
            for (PracticeSubmission s : practice.findBySalonIdAndStatusOrderByCreatedAtAsc(salon, PracticeSubmission.Status.SUBMITTED)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", s.getId());
                m.put("studentName", s.getStudentName());
                m.put("title", s.getTitle());
                m.put("activity", s.getActivity());
                m.put("createdAt", s.getCreatedAt());
                toGrade.add(m);
            }
            servicesToConfirm = logs.findBySalonIdAndStatusOrderByCreatedAtAsc(salon, ServiceLog.Status.PENDING).size();
        }

        Map<String, Object> approvals = new LinkedHashMap<>();
        approvals.put("canApprove", approve);
        approvals.put("canGrade", grade);
        approvals.put("consultations", consults);
        approvals.put("practiceToGrade", toGrade.size() > 20 ? toGrade.subList(0, 20) : toGrade);
        approvals.put("practiceToGradeCount", toGrade.size());
        approvals.put("servicesToConfirm", servicesToConfirm);

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("help", helpRows.size());
        counts.put("urgent", helpRows.stream().filter(r -> Boolean.TRUE.equals(r.get("urgent"))).count());
        counts.put("timersRunning", timerRows.stream().filter(t -> "RUNNING".equals(t.get("status"))).count());
        counts.put("timersDue", timerRows.stream().filter(t -> "RANG".equals(t.get("status"))).count());
        counts.put("approvals", consults.size() + toGrade.size() + servicesToConfirm);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", salon);
        m.put("serverTime", Instant.now());
        m.put("counts", counts);
        m.put("help", helpRows);
        m.put("timers", timerRows);
        m.put("approvals", approvals);
        m.put("people", people(salon, p.getUserId()));
        return m;
    }

    /** Students and stylists of the salon (not the viewer, who picks "Myself"), for setting a timer for someone. */
    private List<Map<String, Object>> people(Long salon, Long viewer) {
        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        for (Role r : List.of(Role.ROLE_STUDENT, Role.ROLE_STYLIST)) {
            for (User u : users.findBySalonIdAndRole(salon, r)) {
                if (!u.isActive() || out.containsKey(u.getUserId()) || u.getUserId().equals(viewer)) continue;
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("userId", u.getUserId());
                m.put("fullName", u.getFullName());
                m.put("role", r == Role.ROLE_STUDENT ? "STUDENT" : "STYLIST");
                out.put(u.getUserId(), m);
            }
        }
        List<Map<String, Object>> list = new ArrayList<>(out.values());
        list.sort(Comparator.comparing(m -> String.valueOf(m.get("fullName")).toLowerCase(Locale.ROOT)));
        return list;
    }

    // ------------------------------------------------------------------ helpers

    private static Long salonFor(UserPrincipal p, Long salonId) {
        Long salon = AccessRules.isAdmin(p) && salonId != null ? salonId : p.getSalonId();
        if (salon == null) throw new IllegalArgumentException("Pick a salon first");
        return salon;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> payload(String s) {
        if (s == null || s.isBlank()) return Map.of();
        try {
            return json.readValue(s, Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String trim(String s, int max, String what) {
        if (s == null) return null;
        String t = s.trim().replaceAll("\\s+", " ");
        if (t.isEmpty()) return null;
        if (t.length() > max) throw new IllegalArgumentException(what + " can be up to " + max + " characters");
        return t;
    }

    static String lengthText(int seconds) {
        if (seconds < 60) return seconds + " sec";
        int m = seconds / 60;
        if (m < 60) return m + " min";
        return (m / 60) + " h" + (m % 60 > 0 ? " " + (m % 60) + " min" : "");
    }
}
