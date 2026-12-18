package com.vela.leave;

import com.vela.catalog.Booking;
import com.vela.catalog.BookingRepository;
import com.vela.config.UsTimeZones;
import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * Leave requests.
 * <ul>
 *   <li>Stylists ask; people whose role may approve stylists' leave decide (by default the salon manager).</li>
 *   <li>Students ask; people whose role may approve any student's leave decide (by default the manager), or
 *       their assigned stylist (mentor) when that stylist's role may approve their own students' leave.</li>
 *   <li>Admins may decide anything. See {@link Permission}.</li>
 *   <li>Approved stylist leave blocks bookings with that stylist on those days.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class LeaveService {

    static final int MAX_DAYS = 60;
    private static final List<LeaveRequest.Status> OPEN = List.of(LeaveRequest.Status.PENDING, LeaveRequest.Status.APPROVED);

    private final LeaveRequestRepository leaves;
    private final StudentMentorRepository mentors;
    private final UserRepository users;
    private final SalonRepository salons;
    private final BookingRepository bookings;
    private final AccessRules access;
    private final com.vela.notify.Notifier notifier;

    private static boolean isAdmin(UserPrincipal p) {
        return AccessRules.isAdmin(p);
    }

    private ZoneId zoneOf(Long salonId) {
        Salon s = salonId != null ? salons.findById(salonId).orElse(null) : null;
        return ZoneId.of(UsTimeZones.orDefault(s != null ? s.getTimeZone() : null));
    }

    // ------------------------------------------------------------------ ask

    public record LeaveInput(LocalDate startDate, LocalDate endDate, LeaveRequest.Type type, String reason) {}

    @Transactional
    public Map<String, Object> request(LeaveInput in) {
        UserPrincipal p = access.current();
        String role = AccessRules.has(p, Role.ROLE_STYLIST) ? "ROLE_STYLIST"
                : AccessRules.has(p, Role.ROLE_STUDENT) ? "ROLE_STUDENT" : null;
        if (role == null) throw new AccessDeniedException("Only stylists and students request leave here");
        if (p.getSalonId() == null) throw new IllegalArgumentException("You are not assigned to a salon yet");
        if (in.startDate() == null || in.endDate() == null) throw new IllegalArgumentException("Pick the first and last day");
        if (in.endDate().isBefore(in.startDate())) throw new IllegalArgumentException("The last day can't be before the first day");
        LocalDate today = LocalDate.now(zoneOf(p.getSalonId()));
        if (in.startDate().isBefore(today)) throw new IllegalArgumentException("Leave can't start in the past");
        if (in.endDate().toEpochDay() - in.startDate().toEpochDay() + 1 > MAX_DAYS) {
            throw new IllegalArgumentException("Ask for at most " + MAX_DAYS + " days at a time");
        }
        if (in.type() == null) throw new IllegalArgumentException("Choose a type of leave");
        if (!leaves.overlapping(p.getUserId(), in.startDate(), in.endDate(), OPEN).isEmpty()) {
            throw new IllegalArgumentException("You already have leave requested or approved on some of these days");
        }
        String reason = in.reason() == null ? null : in.reason().trim();
        if (reason != null && reason.length() > 500) reason = reason.substring(0, 500);
        LeaveRequest l = leaves.save(LeaveRequest.builder()
                .userId(p.getUserId()).userName(p.getFullName()).requesterRole(role).salonId(p.getSalonId())
                .startDate(in.startDate()).endDate(in.endDate()).type(in.type()).reason(reason).build());
        return json(l, null);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> mine() {
        UserPrincipal p = access.current();
        return leaves.findByUserIdOrderByStartDateDesc(p.getUserId()).stream()
                .filter(l -> com.vela.school.EnrolmentService.atSalon(l.getSalonId(), p.getSalonId())).map(l -> json(l, null)).toList();
    }

    /** The requester withdraws a pending request, or an approved one that hasn't started. */
    @Transactional
    public Map<String, Object> cancel(Long id) {
        UserPrincipal p = access.current();
        LeaveRequest l = leaves.findById(id).orElseThrow(() -> new IllegalArgumentException("Leave request not found"));
        if (!Objects.equals(l.getUserId(), p.getUserId())) throw new AccessDeniedException("You can only cancel your own leave");
        boolean started = !l.getStartDate().isAfter(LocalDate.now(zoneOf(l.getSalonId())));
        if (l.getStatus() == LeaveRequest.Status.APPROVED && started) {
            throw new IllegalArgumentException("This leave has already started. Ask your manager to change it.");
        }
        if (l.getStatus() != LeaveRequest.Status.PENDING && l.getStatus() != LeaveRequest.Status.APPROVED) {
            throw new IllegalArgumentException("This request is already " + l.getStatus().name().toLowerCase());
        }
        l.setStatus(LeaveRequest.Status.CANCELLED);
        return json(leaves.save(l), null);
    }

    // ------------------------------------------------------------------ decide

    private static boolean can(UserPrincipal p, Permission perm) {
        return AccessRules.can(p, perm);
    }

    /** May this person approve or reject that request? Decided by the permissions of their role. */
    private boolean canDecide(UserPrincipal p, LeaveRequest l) {
        if (Objects.equals(l.getUserId(), p.getUserId())) return false;
        if (isAdmin(p)) return true;
        if (!Objects.equals(l.getSalonId(), p.getSalonId())) return false;
        if ("ROLE_STUDENT".equals(l.getRequesterRole())) {
            if (can(p, Permission.LEAVE_APPROVE_STUDENTS)) return true;
            return can(p, Permission.LEAVE_APPROVE_MENTEES)
                    && mentors.findById(l.getUserId()).map(m -> Objects.equals(m.getMentorUserId(), p.getUserId())).orElse(false);
        }
        return can(p, Permission.LEAVE_APPROVE_STAFF);
    }

    /** Pending requests this person decides, from what their role allows. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> toReview() {
        UserPrincipal p = access.current();
        List<LeaveRequest> list;
        if (isAdmin(p) && p.getSalonId() == null) {
            list = leaves.findByStatusOrderByStartDateAsc(LeaveRequest.Status.PENDING);
        } else if (isAdmin(p) || can(p, Permission.LEAVE_APPROVE_STAFF) || can(p, Permission.LEAVE_APPROVE_STUDENTS)) {
            list = leaves.findBySalonIdAndStatusOrderByStartDateAsc(p.getSalonId(), LeaveRequest.Status.PENDING);
        } else if (can(p, Permission.LEAVE_APPROVE_MENTEES)) {
            List<Long> mentees = mentors.findByMentorUserId(p.getUserId()).stream()
                    .filter(sm -> com.vela.school.EnrolmentService.atSalon(sm.getSalonId(), p.getSalonId())).map(StudentMentor::getStudentUserId).toList();
            list = mentees.isEmpty() ? List.of()
                    : leaves.findByUserIdInAndStatusOrderByStartDateAsc(mentees, LeaveRequest.Status.PENDING);
        } else {
            return List.of();
        }
        return list.stream().filter(l -> canDecide(p, l)).map(l -> json(l, affectedBookings(l))).toList();
    }

    @Transactional
    public Map<String, Object> decide(Long id, boolean approve, String note) {
        UserPrincipal p = access.current();
        LeaveRequest l = leaves.findById(id).orElseThrow(() -> new IllegalArgumentException("Leave request not found"));
        if (Objects.equals(l.getUserId(), p.getUserId())) throw new AccessDeniedException("You can't decide your own leave");
        if (!canDecide(p, l)) {
            throw new AccessDeniedException("ROLE_STUDENT".equals(l.getRequesterRole())
                    ? "Your role doesn't allow approving this student's leave"
                    : "Your role doesn't allow approving stylists' leave");
        }
        if (l.getStatus() != LeaveRequest.Status.PENDING) {
            throw new IllegalArgumentException("This request was already " + l.getStatus().name().toLowerCase());
        }
        String clean = note == null ? null : note.trim();
        if (!approve && (clean == null || clean.isEmpty())) throw new IllegalArgumentException("Please give a short reason for rejecting");
        if (approve && !leaves.overlapping(l.getUserId(), l.getStartDate(), l.getEndDate(), List.of(LeaveRequest.Status.APPROVED)).isEmpty()) {
            throw new IllegalArgumentException("This person already has approved leave on some of these days");
        }
        l.setStatus(approve ? LeaveRequest.Status.APPROVED : LeaveRequest.Status.REJECTED);
        l.setDecidedById(p.getUserId());
        l.setDecidedByName(p.getFullName());
        l.setDecisionNote(clean != null && clean.length() > 300 ? clean.substring(0, 300) : clean);
        l.setDecidedAt(LocalDateTime.now());
        LeaveRequest saved = leaves.save(l);
        String days = saved.getStartDate().equals(saved.getEndDate()) ? saved.getStartDate().toString()
                : saved.getStartDate() + " to " + saved.getEndDate();
        notifier.inbox(saved.getUserId(), "LEAVE", approve ? "Leave approved" : "Leave not approved",
                "Your leave for " + days + (approve ? " was approved by " : " was not approved by ") + p.getFullName()
                        + (clean != null && !clean.isEmpty() ? ": " + clean : "."), "leave");
        return json(saved, affectedBookings(saved));
    }

    /** Who is off (approved) or waiting (pending) at the salon in a date range. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> salonCalendar(LocalDate from, LocalDate to, Long salonId) {
        UserPrincipal p = access.current();
        boolean decides = can(p, Permission.LEAVE_APPROVE_STAFF) || can(p, Permission.LEAVE_APPROVE_STUDENTS);
        if (!isAdmin(p) && !decides && !can(p, Permission.LEAVE_VIEW)) {
            throw new AccessDeniedException("Your role doesn't allow seeing who is on leave");
        }
        Long salon = isAdmin(p) && salonId != null ? salonId : p.getSalonId();
        if (salon == null) return List.of();
        LocalDate f = from != null ? from : LocalDate.now(zoneOf(salon));
        LocalDate t = to != null ? to : f.plusDays(30);
        boolean seePending = isAdmin(p) || decides;
        return leaves.salonCalendar(salon, f, t, seePending ? OPEN : List.of(LeaveRequest.Status.APPROVED)).stream()
                .map(l -> json(l, null)).toList();
    }

    /** Used by booking: is this stylist on approved leave that day? */
    @Transactional(readOnly = true)
    public boolean onLeave(Long userId, LocalDate date) {
        return userId != null && !leaves.overlapping(userId, date, date, List.of(LeaveRequest.Status.APPROVED)).isEmpty();
    }

    private Integer affectedBookings(LeaveRequest l) {
        if (!"ROLE_STYLIST".equals(l.getRequesterRole())) return null;
        int n = 0;
        for (LocalDate d = l.getStartDate(); !d.isAfter(l.getEndDate()); d = d.plusDays(1)) {
            n += (int) bookings.findByStylistIdAndBookingDate(l.getUserId(), d).stream()
                    .filter(b -> b.getStatus() == Booking.Status.CONFIRMED).count();
        }
        return n;
    }

    // ------------------------------------------------------------------ mentors (manager)

    /** Students of the salon with their assigned stylist, plus the stylists who can mentor. */
    @Transactional(readOnly = true)
    public Map<String, Object> mentorBoard(Long salonId) {
        UserPrincipal p = access.current();
        if (!can(p, Permission.MENTORS_ASSIGN)) throw new AccessDeniedException("Your role doesn't allow assigning mentors");
        Long salon = isAdmin(p) && salonId != null ? salonId : p.getSalonId();
        if (salon == null) throw new IllegalArgumentException("Pick a salon");
        List<Map<String, Object>> students = new ArrayList<>();
        for (User u : users.findBySalonIdAndRole(salon, Role.ROLE_STUDENT)) {
            if (!u.isActive()) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", u.getUserId());
            m.put("fullName", u.getFullName());
            StudentMentor sm = mentors.findById(u.getUserId()).orElse(null);
            m.put("mentorUserId", sm != null ? sm.getMentorUserId() : null);
            m.put("mentorName", sm != null ? users.findById(sm.getMentorUserId()).map(User::getFullName).orElse(null) : null);
            students.add(m);
        }
        List<Map<String, Object>> stylists = new ArrayList<>();
        for (User u : users.findBySalonIdAndRole(salon, Role.ROLE_STYLIST)) {
            if (!u.isActive()) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", u.getUserId());
            m.put("fullName", u.getFullName());
            m.put("licensed", u.isLicenseValid());
            stylists.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("salonId", salon);
        out.put("students", students);
        out.put("stylists", stylists);
        return out;
    }

    /** Assign (or clear with null) a student's mentor stylist. Same salon only. */
    @Transactional
    public Map<String, Object> assignMentor(Long studentId, Long mentorId) {
        UserPrincipal p = access.current();
        if (!can(p, Permission.MENTORS_ASSIGN)) throw new AccessDeniedException("Your role doesn't allow assigning mentors");
        User student = users.findById(studentId).orElseThrow(() -> new IllegalArgumentException("Student not found"));
        if (!student.hasRole(Role.ROLE_STUDENT)) throw new IllegalArgumentException(student.getFullName() + " is not a student");
        Long salon = student.getSalon() != null ? student.getSalon().getSalonId() : null;
        if (!isAdmin(p) && !Objects.equals(salon, p.getSalonId())) {
            throw new AccessDeniedException("This student belongs to another salon");
        }
        if (mentorId == null) {
            mentors.deleteById(studentId);
        } else {
            User mentor = users.findById(mentorId).orElseThrow(() -> new IllegalArgumentException("Stylist not found"));
            if (!mentor.hasRole(Role.ROLE_STYLIST)) throw new IllegalArgumentException(mentor.getFullName() + " is not a stylist");
            Long mentorSalon = mentor.getSalon() != null ? mentor.getSalon().getSalonId() : null;
            if (!Objects.equals(mentorSalon, salon)) throw new IllegalArgumentException(mentor.getFullName() + " works at another salon");
            StudentMentor sm = mentors.findById(studentId).orElseGet(() -> StudentMentor.builder().studentUserId(studentId).build());
            sm.setMentorUserId(mentorId);
            sm.setSalonId(salon);
            sm.setAssignedByName(p.getFullName());
            mentors.save(sm);
        }
        return mentorBoard(salon);
    }

    // ------------------------------------------------------------------ JSON

    private Map<String, Object> json(LeaveRequest l, Integer affected) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", l.getId());
        m.put("userId", l.getUserId());
        m.put("userName", l.getUserName());
        m.put("role", l.getRequesterRole());
        m.put("salonId", l.getSalonId());
        m.put("startDate", l.getStartDate().toString());
        m.put("endDate", l.getEndDate().toString());
        m.put("days", l.days());
        m.put("type", l.getType());
        m.put("reason", l.getReason());
        m.put("status", l.getStatus());
        m.put("decidedByName", l.getDecidedByName());
        m.put("decisionNote", l.getDecisionNote());
        m.put("decidedAt", l.getDecidedAt());
        m.put("createdAt", l.getCreatedAt());
        if ("ROLE_STUDENT".equals(l.getRequesterRole())) {
            mentors.findById(l.getUserId()).flatMap(sm -> users.findById(sm.getMentorUserId()))
                    .ifPresent(u -> m.put("mentorName", u.getFullName()));
        }
        if (affected != null) m.put("bookingsAffected", affected);
        return m;
    }
}
