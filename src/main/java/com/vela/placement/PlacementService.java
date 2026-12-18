package com.vela.placement;

import com.vela.academy.ServiceCounter;
import com.vela.academy.ServiceLog;
import com.vela.academy.ServiceLogRepository;
import com.vela.entity.*;
import com.vela.notify.Notifier;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.roles.PermissionResolver;
import com.vela.roles.StandardRoles;
import com.vela.school.AttendanceEntry;
import com.vela.school.AttendanceEntryRepository;
import com.vela.school.EnrolmentService;
import com.vela.school.EnrolmentStatus;
import com.vela.school.StudentProgress;
import com.vela.school.StudentProgressRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import com.vela.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.TextStyle;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Placements: a school's students working for a while at a partner salon, with a mentor there.
 *
 * The school asks a salon to be a partner and the salon accepts (or the Admin links them). The school places a student
 * (dates, days and hours); the salon accepts and picks a mentor. The student clocks in and logs services at the salon;
 * those hours count toward the school's total, marked with the salon's name, and the salon confirms them. The salon
 * sees only what the placement needs: name, school, programme, dates, mentor, hours and services there. Never grades,
 * leave or the school's other records. Ending anything keeps it and its history.
 */
@Service
@RequiredArgsConstructor
public class PlacementService {

    static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");

    private final PartnerLinkRepository links;
    private final PlacementRepository placements;
    private final SalonRepository salons;
    private final UserRepository users;
    private final AttendanceEntryRepository entries;
    private final ServiceLogRepository logs;
    private final StudentProgressRepository progressRepo;
    private final PermissionResolver permissions;
    private final AccessRules access;
    private final Notifier notifier;
    private final ServiceCounter counter;
    private final AuditLogService audit;

    // ------------------------------------------------------------------ helpers

    private static boolean manages(UserPrincipal p) {
        return AccessRules.isAdmin(p) || AccessRules.can(p, Permission.PLACEMENTS_MANAGE);
    }

    private void requireManage(UserPrincipal p) {
        if (!manages(p)) throw new AccessDeniedException("Your role doesn't allow this: place students at partner salons");
    }

    /** The business a screen is about: the Admin may pick one, everyone else has their own. */
    private static Long business(UserPrincipal p, Long salonId) {
        if (AccessRules.isAdmin(p)) return salonId;
        if (p.getSalonId() == null) throw new AccessDeniedException("Your account is not linked to a school or salon");
        return p.getSalonId();
    }

    private Salon salon(Long id) {
        return salons.findById(id == null ? -1L : id).orElseThrow(() -> new IllegalArgumentException("School or salon not found"));
    }

    private String nameOf(Long id) {
        return id == null ? null : salons.findById(id).map(Salon::getName).orElse("A business");
    }

    private static boolean onSide(UserPrincipal p, Long salonId) {
        return AccessRules.isAdmin(p) || Objects.equals(p.getSalonId(), salonId);
    }

    private static String label(PartnerLink.Status s) {
        return switch (s) {
            case REQUESTED -> "Waiting for the salon";
            case ACTIVE -> "Partners";
            case DECLINED -> "Declined";
            case ENDED -> "Ended";
        };
    }

    LocalDate today(Long salonId) {
        return counter.today(salonId);
    }

    /** Upcoming, on placement now, finished (by its dates), or the stored status. */
    String label(Placement pl, LocalDate today) {
        return switch (pl.getStatus()) {
            case PROPOSED -> "Waiting for the salon";
            case DECLINED -> "Declined";
            case ENDED -> "Ended";
            case ACTIVE -> today.isBefore(pl.getStartDate()) ? "Upcoming" : today.isAfter(pl.getEndDate()) ? "Finished" : "On placement";
        };
    }

    /** Waiting, upcoming or running: the placements that still need something. */
    boolean current(Placement pl, LocalDate today) {
        return pl.getStatus() == Placement.Status.PROPOSED
                || (pl.getStatus() == Placement.Status.ACTIVE && !today.isAfter(pl.getEndDate()));
    }

    static Set<DayOfWeek> days(String s) {
        Set<DayOfWeek> out = EnumSet.noneOf(DayOfWeek.class);
        if (s == null) return out;
        for (String d : s.split(",")) {
            try {
                if (!d.isBlank()) out.add(DayOfWeek.valueOf(d.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }

    static String dayLabels(Set<DayOfWeek> days) {
        return days.stream().sorted().map(d -> d.getDisplayName(TextStyle.SHORT, Locale.US)).collect(Collectors.joining(", "));
    }

    private void tell(Long salonContext, Collection<Long> userIds, String title, String body) {
        for (Long id : new LinkedHashSet<>(userIds)) {
            if (id != null) notifier.inboxAt(salonContext, id, "PLACEMENT", title, body, "placements");
        }
    }

    private List<Long> managersOf(Long salonId) {
        return permissions.staffWith(salonId, Permission.PLACEMENTS_MANAGE).stream().map(User::getUserId).toList();
    }

    private void log(String action, String what, String type, Long id, String name, UserPrincipal by) {
        try {
            audit.log(AuditOperationType.UPDATE, AuditCategory.STUDIO_MANAGEMENT, action, what, by.getUserId(), by.getEmail(), by.getFullName(),
                    by.getActiveRole() == null ? null : by.getActiveRole().name(), type, String.valueOf(id), name, null, null, true);
        } catch (RuntimeException ignored) {
            // The change is saved; a missing log line must not undo it.
        }
    }

    // ------------------------------------------------------------------ partner links

    private Map<String, Object> linkJson(PartnerLink l, Long me, UserPrincipal p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", l.getId());
        m.put("schoolId", l.getSchoolId());
        m.put("schoolName", nameOf(l.getSchoolId()));
        m.put("salonId", l.getSalonId());
        m.put("salonName", nameOf(l.getSalonId()));
        m.put("status", l.getStatus().name());
        m.put("label", label(l.getStatus()));
        // which side the viewer is on: "school" (they asked) or "salon" (they were asked)
        m.put("side", me == null ? null : Objects.equals(me, l.getSchoolId()) ? "school" : "salon");
        m.put("note", l.getNote());
        m.put("requestedByName", l.getRequestedByName());
        m.put("requestedAt", l.getRequestedAt());
        m.put("answeredByName", l.getAnsweredByName());
        m.put("answeredAt", l.getAnsweredAt());
        m.put("endedByName", l.getEndedByName());
        m.put("endedAt", l.getEndedAt());
        LocalDate today = today(l.getSchoolId());
        m.put("currentPlacements", placements.findBySchoolIdOrderByStartDateDescIdDesc(l.getSchoolId()).stream()
                .filter(x -> Objects.equals(x.getSalonId(), l.getSalonId()) && current(x, today)).count());
        boolean manage = manages(p);
        boolean salonSide = onSide(p, l.getSalonId());
        m.put("canAnswer", manage && salonSide && l.getStatus() == PartnerLink.Status.REQUESTED);
        m.put("canEnd", manage && (onSide(p, l.getSchoolId()) || salonSide)
                && (l.getStatus() == PartnerLink.Status.ACTIVE || l.getStatus() == PartnerLink.Status.REQUESTED));
        return m;
    }

    /** Partner links of the viewer's business (the Admin: of one business, or all). Schools also get the salons they can ask. */
    @Transactional(readOnly = true)
    public Map<String, Object> partners(Long salonId) {
        UserPrincipal p = access.current();
        Long me = business(p, salonId);
        List<PartnerLink> list = me == null ? links.findAllByOrderByIdDesc() : links.findBySchoolIdOrSalonIdOrderByIdDesc(me, me);
        Map<String, Object> out = new LinkedHashMap<>();
        Salon mine = me == null ? null : salon(me);
        out.put("salonId", me);
        out.put("name", mine == null ? null : mine.getName());
        boolean school = mine != null && StandardRoles.isSchool(mine);
        out.put("isSchool", school);
        out.put("canManage", manages(p));
        out.put("links", list.stream().map(l -> linkJson(l, me, p)).toList());
        List<Map<String, Object>> ask = new ArrayList<>();
        if (school && manages(p)) {
            Set<Long> taken = list.stream().filter(l -> Objects.equals(l.getSchoolId(), me)
                            && (l.getStatus() == PartnerLink.Status.ACTIVE || l.getStatus() == PartnerLink.Status.REQUESTED))
                    .map(PartnerLink::getSalonId).collect(Collectors.toSet());
            for (Salon s : salons.findAll()) {
                if (Objects.equals(s.getSalonId(), me) || taken.contains(s.getSalonId()) || !s.isActive()) continue;
                if ("ACADEMY".equalsIgnoreCase(s.getSalonType())) continue; // a school with no salon floor takes no placements
                ask.add(Map.of("salonId", s.getSalonId(), "name", s.getName(), "address", Objects.toString(s.getAddress(), "")));
            }
            ask.sort(Comparator.comparing(x -> x.get("name").toString()));
        }
        out.put("canAsk", ask);
        return out;
    }

    public record AskInput(Long salonId, String note, Long schoolId) {}

    /** A school asks a salon to take its students on placement. */
    @Transactional
    public Map<String, Object> ask(AskInput in) {
        UserPrincipal p = access.current();
        requireManage(p);
        Long me = business(p, in.schoolId());
        Salon school = salon(me);
        if (!StandardRoles.isSchool(school)) throw new IllegalArgumentException("Only a school can ask a salon to take students on placement");
        Salon target = salon(in.salonId());
        if (Objects.equals(target.getSalonId(), me)) throw new IllegalArgumentException("Pick another salon");
        if (!target.isActive()) throw new IllegalArgumentException(target.getName() + " isn't open on Vela Muse");
        String note = clean(in.note(), 300, "note");
        PartnerLink l = links.findBySchoolIdAndSalonId(me, target.getSalonId()).orElse(null);
        if (l != null && l.getStatus() == PartnerLink.Status.ACTIVE) throw new IllegalArgumentException("You're already partners with " + target.getName());
        if (l != null && l.getStatus() == PartnerLink.Status.REQUESTED) throw new IllegalArgumentException("You've already asked " + target.getName());
        if (l == null) l = PartnerLink.builder().schoolId(me).salonId(target.getSalonId()).build();
        l.setStatus(PartnerLink.Status.REQUESTED);
        l.setNote(note);
        l.setRequestedByUserId(p.getUserId());
        l.setRequestedByName(p.getFullName());
        l.setRequestedAt(Instant.now());
        l.setAnsweredAt(null);
        l.setAnsweredByName(null);
        l.setEndedAt(null);
        l.setEndedByName(null);
        links.save(l);
        tell(target.getSalonId(), managersOf(target.getSalonId()), school.getName() + " asks to be a partner",
                school.getName() + " would like to place its students at " + target.getName() + ". Accept or decline under Placements.");
        log("PARTNER_ASKED", school.getName() + " asked " + target.getName(), "PartnerLink", l.getId(), target.getName(), p);
        return linkJson(l, me, p);
    }

    private PartnerLink link(Long id) {
        return links.findById(id == null ? -1L : id).orElseThrow(() -> new IllegalArgumentException("Partner link not found"));
    }

    @Transactional
    public Map<String, Object> answer(Long id, boolean yes) {
        UserPrincipal p = access.current();
        requireManage(p);
        PartnerLink l = link(id);
        if (!onSide(p, l.getSalonId())) throw new AccessDeniedException("Only the salon that was asked can answer");
        if (l.getStatus() != PartnerLink.Status.REQUESTED) throw new IllegalArgumentException("This was already answered");
        l.setStatus(yes ? PartnerLink.Status.ACTIVE : PartnerLink.Status.DECLINED);
        l.setAnsweredByName(p.getFullName());
        l.setAnsweredAt(Instant.now());
        links.save(l);
        String salonName = nameOf(l.getSalonId());
        List<Long> who = new ArrayList<>(managersOf(l.getSchoolId()));
        who.add(l.getRequestedByUserId());
        tell(l.getSchoolId(), who, yes ? salonName + " is now a partner" : salonName + " declined",
                yes ? "You can place students at " + salonName + " under Placements." : salonName + " declined your partner request.");
        log(yes ? "PARTNER_ACCEPTED" : "PARTNER_DECLINED", salonName + (yes ? " accepted " : " declined ") + nameOf(l.getSchoolId()),
                "PartnerLink", l.getId(), salonName, p);
        return linkJson(l, AccessRules.isAdmin(p) ? null : p.getSalonId(), p);
    }

    /** Either side ends a partnership (or the school takes back its request). Its current placements end too. */
    @Transactional
    public Map<String, Object> endLink(Long id) {
        UserPrincipal p = access.current();
        requireManage(p);
        PartnerLink l = link(id);
        if (!onSide(p, l.getSchoolId()) && !onSide(p, l.getSalonId())) throw new AccessDeniedException("This partnership belongs to other businesses");
        if (l.getStatus() != PartnerLink.Status.ACTIVE && l.getStatus() != PartnerLink.Status.REQUESTED) {
            throw new IllegalArgumentException("This partnership has already ended");
        }
        boolean request = l.getStatus() == PartnerLink.Status.REQUESTED;
        l.setStatus(PartnerLink.Status.ENDED);
        l.setEndedByName(p.getFullName());
        l.setEndedAt(Instant.now());
        links.save(l);
        int ended = 0;
        LocalDate today = today(l.getSchoolId());
        for (Placement pl : placements.findBySchoolIdOrderByStartDateDescIdDesc(l.getSchoolId())) {
            if (!Objects.equals(pl.getSalonId(), l.getSalonId()) || !current(pl, today)) continue;
            close(pl, p, "The partnership ended");
            ended++;
        }
        boolean bySchool = onSide(p, l.getSchoolId()) && !AccessRules.isAdmin(p);
        Long other = bySchool ? l.getSalonId() : l.getSchoolId();
        String school = nameOf(l.getSchoolId()), salonName = nameOf(l.getSalonId());
        if (!request || !bySchool) {
            tell(other, managersOf(other), "Partnership ended", school + " and " + salonName + " are no longer partners"
                    + (ended > 0 ? ". " + ended + " current placement" + (ended == 1 ? " was" : "s were") + " ended." : "."));
        }
        log("PARTNER_ENDED", school + " and " + salonName, "PartnerLink", l.getId(), salonName, p);
        Map<String, Object> m = linkJson(l, AccessRules.isAdmin(p) ? null : p.getSalonId(), p);
        m.put("message", request ? "Request taken back" : "Partnership ended" + (ended > 0 ? "; " + ended + " current placement" + (ended == 1 ? "" : "s") + " ended" : ""));
        return m;
    }

    /** The Admin links a school and a salon straight away. */
    @Transactional
    public Map<String, Object> adminLink(Long schoolId, Long salonId) {
        UserPrincipal p = access.current();
        if (!AccessRules.isAdmin(p)) throw new AccessDeniedException("Only the Admin can link businesses directly");
        Salon school = salon(schoolId), target = salon(salonId);
        if (!StandardRoles.isSchool(school)) throw new IllegalArgumentException(school.getName() + " isn't a school");
        if (Objects.equals(schoolId, salonId)) throw new IllegalArgumentException("Pick two different businesses");
        PartnerLink l = links.findBySchoolIdAndSalonId(schoolId, salonId).orElse(PartnerLink.builder().schoolId(schoolId).salonId(salonId).build());
        if (l.getStatus() == PartnerLink.Status.ACTIVE) throw new IllegalArgumentException("They're already partners");
        l.setStatus(PartnerLink.Status.ACTIVE);
        l.setRequestedByName(p.getFullName());
        l.setRequestedAt(Instant.now());
        l.setAnsweredByName(p.getFullName());
        l.setAnsweredAt(Instant.now());
        l.setEndedAt(null);
        l.setEndedByName(null);
        links.save(l);
        tell(schoolId, managersOf(schoolId), target.getName() + " is now a partner", "Vela Muse linked you with " + target.getName() + ". You can place students there under Placements.");
        tell(salonId, managersOf(salonId), school.getName() + " is now a partner", "Vela Muse linked you with " + school.getName() + ". Its students can be placed with you.");
        log("PARTNER_LINKED", school.getName() + " and " + target.getName(), "PartnerLink", l.getId(), target.getName(), p);
        return linkJson(l, null, p);
    }

    // ------------------------------------------------------------------ placements

    private Placement placement(Long id) {
        return placements.findById(id == null ? -1L : id).orElseThrow(() -> new IllegalArgumentException("Placement not found"));
    }

    private static String clean(String s, int max, String what) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        if (t.length() > max) throw new IllegalArgumentException("Keep the " + what + " under " + max + " characters");
        return t;
    }

    private static LocalTime time(String s, String what) {
        try {
            return LocalTime.parse(s.trim(), HM);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new IllegalArgumentException(what + " must look like 09:00");
        }
    }

    private boolean salonSide(UserPrincipal p, Placement pl) {
        return AccessRules.isAdmin(p) || (Objects.equals(p.getSalonId(), pl.getSalonId()) && manages(p));
    }

    private boolean schoolSide(UserPrincipal p, Placement pl) {
        return AccessRules.isAdmin(p) || (Objects.equals(p.getSalonId(), pl.getSchoolId()) && manages(p));
    }

    private boolean mentor(UserPrincipal p, Placement pl) {
        return Objects.equals(p.getUserId(), pl.getMentorUserId()) && Objects.equals(p.getSalonId(), pl.getSalonId());
    }

    private boolean canSee(UserPrincipal p, Placement pl) {
        return salonSide(p, pl) || schoolSide(p, pl) || mentor(p, pl) || Objects.equals(p.getUserId(), pl.getStudentUserId());
    }

    /** Confirms hours and services at the salon: its placement managers and the student's mentor. */
    private boolean confirms(UserPrincipal p, Placement pl) {
        return salonSide(p, pl) || mentor(p, pl);
    }

    private int[] minutes(Placement pl) {
        int ok = 0, waiting = 0;
        for (AttendanceEntry e : entries.findByStudentUserIdOrderByDayDescIdDesc(pl.getStudentUserId())) {
            if (!Objects.equals(e.getPlacementId(), pl.getId())) continue;
            if (e.getStatus() == AttendanceEntry.Status.CONFIRMED) ok += e.getMinutes();
            else if (e.getStatus() == AttendanceEntry.Status.PENDING) waiting += e.getMinutes();
        }
        return new int[]{ok, waiting};
    }

    static double h1(int minutes) {
        return Math.round(minutes / 6.0) / 10.0;
    }

    Map<String, Object> rowJson(Placement pl, UserPrincipal p) {
        LocalDate today = today(pl.getSchoolId());
        Salon at = salons.findById(pl.getSalonId()).orElse(null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", pl.getId());
        m.put("schoolId", pl.getSchoolId());
        m.put("schoolName", nameOf(pl.getSchoolId()));
        m.put("salonId", pl.getSalonId());
        m.put("salonName", at == null ? null : at.getName());
        m.put("salonAddress", at == null ? null : at.getAddress());
        m.put("studentUserId", pl.getStudentUserId());
        m.put("studentName", pl.getStudentName());
        User s = users.findById(pl.getStudentUserId()).orElse(null);
        m.put("studentEmail", s == null ? null : s.getEmail());
        m.put("studentAvatarUrl", s == null ? null : s.getAvatarUrl());
        StudentProgress prog = progressRepo.findById(pl.getStudentUserId()).filter(x -> Objects.equals(x.getSalonId(), pl.getSchoolId())).orElse(null);
        m.put("programme", prog == null ? null : prog.getProgramme());
        m.put("startDate", pl.getStartDate());
        m.put("endDate", pl.getEndDate());
        Set<DayOfWeek> d = days(pl.getDays());
        m.put("days", d.stream().sorted().map(Enum::name).toList());
        m.put("dayLabels", dayLabels(d));
        m.put("startTime", pl.getStartTime().format(HM));
        m.put("endTime", pl.getEndTime().format(HM));
        m.put("note", pl.getNote());
        m.put("status", pl.getStatus().name());
        m.put("label", label(pl, today));
        m.put("current", current(pl, today));
        m.put("mentorUserId", pl.getMentorUserId());
        m.put("mentorName", pl.getMentorName());
        m.put("proposedByName", pl.getProposedByName());
        m.put("proposedAt", pl.getProposedAt());
        m.put("answeredByName", pl.getAnsweredByName());
        m.put("answeredAt", pl.getAnsweredAt());
        m.put("declineReason", pl.getDeclineReason());
        m.put("endedByName", pl.getEndedByName());
        m.put("endedAt", pl.getEndedAt());
        m.put("endReason", pl.getEndReason());
        int[] mins = minutes(pl);
        m.put("hoursConfirmed", h1(mins[0]));
        m.put("hoursWaiting", h1(mins[1]));
        boolean open = pl.getStatus() == Placement.Status.PROPOSED || (pl.getStatus() == Placement.Status.ACTIVE && !today.isAfter(pl.getEndDate()));
        m.put("canAnswer", p != null && pl.getStatus() == Placement.Status.PROPOSED && salonSide(p, pl));
        m.put("canSetMentor", p != null && pl.getStatus() == Placement.Status.ACTIVE && open && salonSide(p, pl));
        m.put("canEnd", p != null && open && (salonSide(p, pl) || schoolSide(p, pl)));
        m.put("canConfirm", p != null && confirms(p, pl));
        return m;
    }

    public record PlaceInput(Long studentId, Long salonId, LocalDate startDate, LocalDate endDate, List<String> days,
                             String startTime, String endTime, String note, Long schoolId) {}

    /** The school places a student at a partner salon; the salon accepts and picks a mentor. */
    @Transactional
    public Map<String, Object> place(PlaceInput in) {
        UserPrincipal p = access.current();
        requireManage(p);
        Long school = business(p, in.schoolId());
        if (school == null) throw new IllegalArgumentException("Pick a school first");
        User st = users.findById(in.studentId() == null ? -1L : in.studentId()).orElseThrow(() -> new IllegalArgumentException("Pick the student"));
        Long theirs = st.getSalon() == null ? null : st.getSalon().getSalonId();
        if (!st.hasRole(Role.ROLE_STUDENT) || !Objects.equals(theirs, school)) throw new IllegalArgumentException(st.getFullName() + " isn't a student of this school");
        StudentProgress prog = progressRepo.findById(st.getUserId()).orElse(null);
        if (EnrolmentService.statusOf(st, prog) != EnrolmentStatus.ACTIVE) {
            throw new IllegalArgumentException(st.getFullName() + " isn't an active student. Only active students can be placed.");
        }
        Salon at = salon(in.salonId());
        PartnerLink l = links.findBySchoolIdAndSalonId(school, at.getSalonId()).orElse(null);
        if (l == null || l.getStatus() != PartnerLink.Status.ACTIVE) throw new IllegalArgumentException(at.getName() + " isn't a partner of your school yet");
        LocalDate today = today(school);
        if (in.startDate() == null || in.endDate() == null) throw new IllegalArgumentException("Pick the start and end dates");
        if (in.endDate().isBefore(in.startDate())) throw new IllegalArgumentException("The end date must be on or after the start date");
        if (in.endDate().isBefore(today)) throw new IllegalArgumentException("The end date is in the past");
        if (in.endDate().isAfter(in.startDate().plusYears(2))) throw new IllegalArgumentException("A placement can last up to two years");
        Set<DayOfWeek> d = days(in.days() == null ? null : String.join(",", in.days()));
        if (d.isEmpty()) throw new IllegalArgumentException("Pick the days of the week");
        LocalTime a = time(in.startTime(), "Start time"), b = time(in.endTime(), "End time");
        if (!b.isAfter(a)) throw new IllegalArgumentException("The end time must be after the start time");
        for (Placement o : placements.findByStudentUserIdAndStatusIn(st.getUserId(), List.of(Placement.Status.PROPOSED, Placement.Status.ACTIVE))) {
            if (!o.getStartDate().isAfter(in.endDate()) && !in.startDate().isAfter(o.getEndDate())) {
                throw new IllegalArgumentException(st.getFullName() + " already has a placement at " + nameOf(o.getSalonId()) + " from "
                        + o.getStartDate() + " to " + o.getEndDate() + ". End it first, or pick other dates.");
            }
        }
        Placement pl = Placement.builder().schoolId(school).salonId(at.getSalonId()).studentUserId(st.getUserId()).studentName(st.getFullName())
                .startDate(in.startDate()).endDate(in.endDate())
                .days(d.stream().sorted().map(Enum::name).collect(Collectors.joining(",")))
                .startTime(a).endTime(b).note(clean(in.note(), 300, "note")).status(Placement.Status.PROPOSED)
                .proposedByUserId(p.getUserId()).proposedByName(p.getFullName()).proposedAt(Instant.now()).build();
        placements.save(pl);
        tell(at.getSalonId(), managersOf(at.getSalonId()), "Placement request: " + st.getFullName(),
                nameOf(school) + " would like to place " + st.getFullName() + " with you from " + pl.getStartDate() + " to " + pl.getEndDate()
                        + ". Accept and choose a mentor under Placements.");
        log("PLACEMENT_PROPOSED", st.getFullName() + " at " + at.getName(), "Placement", pl.getId(), st.getFullName(), p);
        return rowJson(pl, p);
    }

    private User mentorAt(Long salonId, Long userId) {
        User m = users.findById(userId == null ? -1L : userId).orElseThrow(() -> new IllegalArgumentException("Pick a mentor"));
        boolean here = users.findBySalonIdAndRole(salonId, Role.ROLE_STYLIST).stream().anyMatch(u -> u.getUserId().equals(m.getUserId()))
                || users.findBySalonIdAndRole(salonId, Role.ROLE_MANAGER).stream().anyMatch(u -> u.getUserId().equals(m.getUserId()));
        if (!here || !m.isActive()) throw new IllegalArgumentException("Pick a stylist or manager who works at the salon");
        return m;
    }

    /** Stylists and managers of the salon who can mentor a placed student. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> mentorChoices(Long id) {
        UserPrincipal p = access.current();
        Placement pl = placement(id);
        if (!salonSide(p, pl)) throw new AccessDeniedException("Only the salon chooses the mentor");
        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        for (Role r : List.of(Role.ROLE_STYLIST, Role.ROLE_MANAGER)) {
            for (User u : users.findBySalonIdAndRole(pl.getSalonId(), r)) {
                if (u.isActive()) out.putIfAbsent(u.getUserId(), Map.of("userId", u.getUserId(), "fullName", u.getFullName(),
                        "role", r == Role.ROLE_MANAGER ? "Manager" : "Stylist"));
            }
        }
        return new ArrayList<>(out.values());
    }

    @Transactional
    public Map<String, Object> accept(Long id, Long mentorUserId) {
        UserPrincipal p = access.current();
        Placement pl = placement(id);
        if (!salonSide(p, pl)) throw new AccessDeniedException("Only the salon can accept a placement");
        if (pl.getStatus() != Placement.Status.PROPOSED) throw new IllegalArgumentException("This placement was already answered");
        User m = mentorAt(pl.getSalonId(), mentorUserId);
        pl.setStatus(Placement.Status.ACTIVE);
        pl.setMentorUserId(m.getUserId());
        pl.setMentorName(m.getFullName());
        pl.setAnsweredByName(p.getFullName());
        pl.setAnsweredAt(Instant.now());
        placements.save(pl);
        String salonName = nameOf(pl.getSalonId());
        String when = pl.getStartDate() + " to " + pl.getEndDate() + ", " + dayLabels(days(pl.getDays())) + " " + pl.getStartTime().format(HM)
                + "–" + pl.getEndTime().format(HM);
        tell(pl.getSchoolId(), List.of(pl.getStudentUserId()), "Your placement at " + salonName,
                "You're placed at " + salonName + " from " + when + ". Your mentor there is " + m.getFullName() + ".");
        List<Long> school = new ArrayList<>(managersOf(pl.getSchoolId()));
        school.add(pl.getProposedByUserId());
        tell(pl.getSchoolId(), school, salonName + " accepted " + pl.getStudentName(), "Mentor: " + m.getFullName() + ". " + when + ".");
        tell(pl.getSalonId(), List.of(m.getUserId()), "You're mentoring " + pl.getStudentName(),
                pl.getStudentName() + " from " + nameOf(pl.getSchoolId()) + " is placed with you, " + when + ".");
        log("PLACEMENT_ACCEPTED", pl.getStudentName() + " at " + salonName + ", mentor " + m.getFullName(), "Placement", pl.getId(), pl.getStudentName(), p);
        return rowJson(pl, p);
    }

    @Transactional
    public Map<String, Object> decline(Long id, String reason) {
        UserPrincipal p = access.current();
        Placement pl = placement(id);
        if (!salonSide(p, pl)) throw new AccessDeniedException("Only the salon can decline a placement");
        if (pl.getStatus() != Placement.Status.PROPOSED) throw new IllegalArgumentException("This placement was already answered");
        pl.setStatus(Placement.Status.DECLINED);
        pl.setDeclineReason(clean(reason, 300, "reason"));
        pl.setAnsweredByName(p.getFullName());
        pl.setAnsweredAt(Instant.now());
        placements.save(pl);
        String salonName = nameOf(pl.getSalonId());
        List<Long> school = new ArrayList<>(managersOf(pl.getSchoolId()));
        school.add(pl.getProposedByUserId());
        tell(pl.getSchoolId(), school, salonName + " declined " + pl.getStudentName(),
                pl.getDeclineReason() == null ? "The placement won't go ahead." : "Reason: " + pl.getDeclineReason());
        log("PLACEMENT_DECLINED", pl.getStudentName() + " at " + salonName, "Placement", pl.getId(), pl.getStudentName(), p);
        return rowJson(pl, p);
    }

    @Transactional
    public Map<String, Object> setMentor(Long id, Long mentorUserId) {
        UserPrincipal p = access.current();
        Placement pl = placement(id);
        if (!salonSide(p, pl)) throw new AccessDeniedException("Only the salon chooses the mentor");
        if (pl.getStatus() != Placement.Status.ACTIVE) throw new IllegalArgumentException("Accept the placement first");
        User m = mentorAt(pl.getSalonId(), mentorUserId);
        if (Objects.equals(m.getUserId(), pl.getMentorUserId())) return rowJson(pl, p);
        pl.setMentorUserId(m.getUserId());
        pl.setMentorName(m.getFullName());
        placements.save(pl);
        tell(pl.getSalonId(), List.of(m.getUserId()), "You're mentoring " + pl.getStudentName(),
                pl.getStudentName() + " from " + nameOf(pl.getSchoolId()) + " is placed with you until " + pl.getEndDate() + ".");
        tell(pl.getSchoolId(), List.of(pl.getStudentUserId()), "New mentor at " + nameOf(pl.getSalonId()), "Your mentor there is now " + m.getFullName() + ".");
        log("PLACEMENT_MENTOR", pl.getStudentName() + ": mentor " + m.getFullName(), "Placement", pl.getId(), pl.getStudentName(), p);
        return rowJson(pl, p);
    }

    private void close(Placement pl, UserPrincipal p, String reason) {
        pl.setStatus(Placement.Status.ENDED);
        pl.setEndedByName(p.getFullName());
        pl.setEndedAt(Instant.now());
        pl.setEndReason(reason);
        placements.save(pl);
        // a clock-in at the salon that is still running stays as it is: the student clocks out as usual
        String salonName = nameOf(pl.getSalonId());
        tell(pl.getSchoolId(), List.of(pl.getStudentUserId()), "Placement at " + salonName + " ended",
                "Your placement at " + salonName + " has ended. Your hours there stay on your record.");
        if (pl.getMentorUserId() != null) {
            tell(pl.getSalonId(), List.of(pl.getMentorUserId()), "Placement ended: " + pl.getStudentName(), pl.getStudentName() + "'s placement with you has ended.");
        }
    }

    /** Either side ends a placement (or the school takes back a request). Nothing is deleted. */
    @Transactional
    public Map<String, Object> end(Long id, String reason) {
        UserPrincipal p = access.current();
        Placement pl = placement(id);
        boolean school = schoolSide(p, pl), salon = salonSide(p, pl);
        if (!school && !salon) throw new AccessDeniedException("This placement belongs to other businesses");
        LocalDate today = today(pl.getSchoolId());
        if (!current(pl, today)) throw new IllegalArgumentException("This placement has already ended");
        close(pl, p, clean(reason, 300, "reason"));
        Long other = school && !AccessRules.isAdmin(p) ? pl.getSalonId() : pl.getSchoolId();
        tell(other, managersOf(other), "Placement ended: " + pl.getStudentName(),
                pl.getStudentName() + "'s placement at " + nameOf(pl.getSalonId()) + " was ended by " + p.getFullName()
                        + (pl.getEndReason() == null ? "." : ". Reason: " + pl.getEndReason()));
        log("PLACEMENT_ENDED", pl.getStudentName() + " at " + nameOf(pl.getSalonId()), "Placement", pl.getId(), pl.getStudentName(), p);
        return rowJson(pl, p);
    }

    public record Filter(String status, Long salonId, String q) {}

    private boolean matches(Placement pl, Filter f, LocalDate today) {
        String st = f.status() == null ? "CURRENT" : f.status().toUpperCase(Locale.ROOT);
        boolean cur = current(pl, today);
        if (st.equals("CURRENT") && !cur) return false;
        if (st.equals("PAST") && cur) return false;
        if (f.salonId() != null && !Objects.equals(pl.getSalonId(), f.salonId())) return false;
        if (f.q() != null && !f.q().isBlank()) {
            String q = f.q().trim().toLowerCase(Locale.ROOT);
            String hay = (Objects.toString(pl.getStudentName(), "") + " " + Objects.toString(nameOf(pl.getSalonId()), "") + " "
                    + Objects.toString(pl.getMentorName(), "")).toLowerCase(Locale.ROOT);
            if (!hay.contains(q)) return false;
        }
        return true;
    }

    /** The school's placements (the Admin: one school's, or every school's), with filters. */
    @Transactional(readOnly = true)
    public Map<String, Object> schoolList(Long schoolId, Filter f) {
        UserPrincipal p = access.current();
        requireManage(p);
        Long me = business(p, schoolId);
        List<Placement> all = me == null ? placements.findAllByOrderByStartDateDescIdDesc() : placements.findBySchoolIdOrderByStartDateDescIdDesc(me);
        LocalDate today = me == null ? LocalDate.now() : today(me);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schoolId", me);
        out.put("counts", Map.of(
                "CURRENT", all.stream().filter(x -> current(x, today)).count(),
                "PAST", all.stream().filter(x -> !current(x, today)).count(),
                "ALL", all.size()));
        out.put("salons", all.stream().map(Placement::getSalonId).distinct()
                .map(id -> Map.of("salonId", id, "name", nameOf(id))).sorted(Comparator.comparing(x -> x.get("name").toString())).toList());
        out.put("placements", all.stream().filter(x -> matches(x, f, today)).map(x -> rowJson(x, p)).toList());
        return out;
    }

    /** "Students on placement" at a salon: everyone there for its placement managers, their own students for a mentor. */
    @Transactional(readOnly = true)
    public Map<String, Object> salonList(Long salonId, Filter f) {
        UserPrincipal p = access.current();
        Long me = business(p, salonId);
        if (me == null) throw new IllegalArgumentException("Pick a salon first");
        boolean manage = manages(p);
        LocalDate today = today(me);
        List<Placement> all = placements.findBySalonIdOrderByStartDateDescIdDesc(me).stream()
                .filter(x -> manage || Objects.equals(x.getMentorUserId(), p.getUserId()))
                .filter(x -> manage || x.getStatus() != Placement.Status.PROPOSED).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("salonId", me);
        out.put("canManage", manage);
        out.put("waiting", all.stream().filter(x -> x.getStatus() == Placement.Status.PROPOSED).count());
        out.put("counts", Map.of("CURRENT", all.stream().filter(x -> current(x, today)).count(),
                "PAST", all.stream().filter(x -> !current(x, today)).count(), "ALL", all.size()));
        out.put("placements", all.stream().filter(x -> matches(x, new Filter(f.status(), null, f.q()), today)).map(x -> rowJson(x, p)).toList());
        return out;
    }

    /** Whether the Placements area has anything for this person (managers with the permission, mentors, and the Admin). */
    @Transactional(readOnly = true)
    public Map<String, Object> summary() {
        UserPrincipal p = access.current();
        Map<String, Object> m = new LinkedHashMap<>();
        boolean manage = manages(p);
        long mentoring = placements.countByMentorUserIdAndStatus(p.getUserId(), Placement.Status.ACTIVE);
        m.put("canManage", manage);
        m.put("mentoring", mentoring);
        m.put("show", manage || mentoring > 0);
        long waiting = 0;
        if (manage && p.getSalonId() != null) {
            waiting = placements.findBySalonIdOrderByStartDateDescIdDesc(p.getSalonId()).stream().filter(x -> x.getStatus() == Placement.Status.PROPOSED).count()
                    + links.findBySchoolIdOrSalonIdOrderByIdDesc(p.getSalonId(), p.getSalonId()).stream()
                    .filter(l -> l.getStatus() == PartnerLink.Status.REQUESTED && Objects.equals(l.getSalonId(), p.getSalonId())).count();
        }
        m.put("waiting", waiting);
        return m;
    }

    /** One placement: its details, the hours at the salon and the services done there. */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(Long id) {
        UserPrincipal p = access.current();
        Placement pl = placement(id);
        if (!canSee(p, pl)) throw new AccessDeniedException("This placement belongs to other businesses");
        Map<String, Object> m = rowJson(pl, p);
        boolean confirm = confirms(p, pl);
        List<Map<String, Object>> hrs = new ArrayList<>();
        for (AttendanceEntry e : entries.findByStudentUserIdOrderByDayDescIdDesc(pl.getStudentUserId())) {
            if (!Objects.equals(e.getPlacementId(), pl.getId())) continue;
            Map<String, Object> h = new LinkedHashMap<>();
            h.put("id", e.getId());
            h.put("day", e.getDay());
            h.put("start", e.getStartAt() == null ? null : e.getStartAt().format(HM));
            h.put("end", e.getEndAt() == null ? null : e.getEndAt().format(HM));
            h.put("minutes", e.getMinutes());
            h.put("hours", h1(e.getMinutes()));
            h.put("status", e.getStatus().name());
            h.put("note", e.getNote());
            h.put("confirmedByName", e.getConfirmedByName());
            h.put("rejectReason", e.getRejectReason());
            h.put("canConfirm", confirm && e.getStatus() == AttendanceEntry.Status.PENDING);
            hrs.add(h);
        }
        m.put("entries", hrs);
        List<Map<String, Object>> svc = new ArrayList<>();
        for (ServiceLog l : logs.findByStudentUserIdOrderByPerformedOnDescIdDesc(pl.getStudentUserId())) {
            if (!Objects.equals(l.getPlacementId(), pl.getId())) continue;
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("id", l.getId());
            s.put("service", l.getService());
            s.put("setting", l.getSetting().name());
            s.put("performedOn", l.getPerformedOn());
            s.put("quantity", l.getQuantity());
            s.put("status", l.getStatus().name());
            s.put("note", l.getNote());
            s.put("confirmedByName", l.getConfirmedByName());
            s.put("canConfirm", confirm && l.getStatus() == ServiceLog.Status.PENDING);
            svc.add(s);
        }
        m.put("services", svc);
        m.put("servicesConfirmed", svc.stream().filter(x -> "CONFIRMED".equals(x.get("status"))).mapToInt(x -> (Integer) x.get("quantity")).sum());
        return m;
    }

    /** The salon confirms (or turns down) hours the student recorded there. */
    @Transactional
    public Map<String, Object> answerHours(Long entryId, boolean ok, String reason) {
        UserPrincipal p = access.current();
        AttendanceEntry e = entries.findById(entryId == null ? -1L : entryId).orElseThrow(() -> new IllegalArgumentException("Entry not found"));
        if (e.getPlacementId() == null) throw new IllegalArgumentException("These hours weren't at a placement");
        Placement pl = placement(e.getPlacementId());
        if (!confirms(p, pl)) throw new AccessDeniedException("Only the salon confirms hours worked there");
        if (e.getStatus() != AttendanceEntry.Status.PENDING) throw new IllegalArgumentException("These hours were already answered");
        e.setStatus(ok ? AttendanceEntry.Status.CONFIRMED : AttendanceEntry.Status.REJECTED);
        e.setConfirmedByUserId(p.getUserId());
        e.setConfirmedByName(p.getFullName());
        e.setConfirmedAt(Instant.now());
        if (!ok) {
            e.setRejectReason(clean(reason, 300, "reason"));
            tell(pl.getSchoolId(), List.of(pl.getStudentUserId()), "Hours at " + nameOf(pl.getSalonId()) + " not confirmed",
                    e.getDay() + ": " + h1(e.getMinutes()) + " h" + (e.getRejectReason() == null ? "" : ". Reason: " + e.getRejectReason()));
        }
        entries.save(e);
        return detail(pl.getId());
    }

    /** The salon confirms a service the student logged there. */
    @Transactional
    public Map<String, Object> confirmService(Long logId) {
        UserPrincipal p = access.current();
        ServiceLog l = logs.findById(logId == null ? -1L : logId).orElseThrow(() -> new IllegalArgumentException("Entry not found"));
        if (l.getPlacementId() == null) throw new IllegalArgumentException("This service wasn't at a placement");
        Placement pl = placement(l.getPlacementId());
        if (!confirms(p, pl)) throw new AccessDeniedException("Only the salon confirms services done there");
        if (l.getStatus() != ServiceLog.Status.CONFIRMED) {
            l.setStatus(ServiceLog.Status.CONFIRMED);
            l.setConfirmedByUserId(p.getUserId());
            l.setConfirmedByName(p.getFullName());
            l.setConfirmedAt(LocalDateTime.now());
            logs.save(l);
        }
        return detail(pl.getId());
    }

    /** The student finished or left the school: their waiting and running placements end, and the salon is told. */
    @Transactional
    public void endForStudent(Long studentId, String reason) {
        UserPrincipal p = access.current();
        for (Placement pl : placements.findByStudentUserIdAndStatusIn(studentId, List.of(Placement.Status.PROPOSED, Placement.Status.ACTIVE))) {
            if (!current(pl, today(pl.getSchoolId()))) continue;
            close(pl, p, reason);
            tell(pl.getSalonId(), managersOf(pl.getSalonId()), "Placement ended: " + pl.getStudentName(),
                    pl.getStudentName() + "'s placement at " + nameOf(pl.getSalonId()) + " ended. " + reason + ".");
        }
    }

    // ------------------------------------------------------------------ the student

    /** The student's placements that aren't over: where, when, with whom, and whether they can clock in there now. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> forStudent(Long studentId, Long schoolId) {
        LocalDate today = today(schoolId);
        DayOfWeek dow = today.getDayOfWeek();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Placement pl : placements.findByStudentUserIdOrderByStartDateDescIdDesc(studentId)) {
            if (pl.getStatus() != Placement.Status.ACTIVE || today.isAfter(pl.getEndDate()) || !Objects.equals(pl.getSchoolId(), schoolId)) continue;
            Map<String, Object> m = rowJson(pl, null);
            m.remove("canAnswer");
            m.remove("canSetMentor");
            m.remove("canEnd");
            m.remove("canConfirm");
            m.put("today", !today.isBefore(pl.getStartDate()) && days(pl.getDays()).contains(dow));
            out.add(m);
        }
        out.sort(Comparator.comparing(x -> (LocalDate) x.get("startDate")));
        return out;
    }

    /** The placement a student clocks in at or logs a service for: theirs, accepted, and on its dates (and days, for a clock-in). */
    public Placement studentPlacement(Long studentId, Long placementId, LocalDate day, boolean clockIn) {
        Placement pl = placement(placementId);
        if (!Objects.equals(pl.getStudentUserId(), studentId)) throw new AccessDeniedException("This isn't your placement");
        if (pl.getStatus() != Placement.Status.ACTIVE) throw new IllegalArgumentException("This placement isn't running");
        if (day.isBefore(pl.getStartDate()) || day.isAfter(pl.getEndDate())) {
            throw new IllegalArgumentException("Your placement at " + nameOf(pl.getSalonId()) + " runs from " + pl.getStartDate() + " to " + pl.getEndDate());
        }
        if (clockIn && !days(pl.getDays()).contains(day.getDayOfWeek())) {
            throw new IllegalArgumentException("Your placement at " + nameOf(pl.getSalonId()) + " is on " + dayLabels(days(pl.getDays())));
        }
        return pl;
    }

    public String salonName(Placement pl) {
        return nameOf(pl.getSalonId());
    }

    // ------------------------------------------------------------------ Excel

    @Transactional(readOnly = true)
    public byte[] exportXlsx(Long schoolId, Filter f) {
        Map<String, Object> d = schoolList(schoolId, f);
        List<List<Object>> out = new ArrayList<>();
        out.add(List.of("Student", "Email", "Programme", "School", "Salon", "Status", "From", "To", "Days", "Hours", "Mentor",
                "Hours confirmed", "Hours waiting", "Placed by", "Ended by", "Reason"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) d.get("placements");
        for (Map<String, Object> r : rows) {
            List<Object> row = new ArrayList<>();
            row.add(r.get("studentName"));
            row.add(r.get("studentEmail"));
            row.add(r.get("programme"));
            row.add(r.get("schoolName"));
            row.add(r.get("salonName"));
            row.add(r.get("label"));
            row.add(r.get("startDate"));
            row.add(r.get("endDate"));
            row.add(r.get("dayLabels"));
            row.add(r.get("startTime") + "–" + r.get("endTime"));
            row.add(r.get("mentorName"));
            row.add(r.get("hoursConfirmed"));
            row.add(r.get("hoursWaiting"));
            row.add(r.get("proposedByName"));
            row.add(r.get("endedByName"));
            row.add(r.get("endReason") != null ? r.get("endReason") : r.get("declineReason"));
            out.add(row);
        }
        return com.vela.importer.XlsxWriter.write("Placements", out);
    }
}
