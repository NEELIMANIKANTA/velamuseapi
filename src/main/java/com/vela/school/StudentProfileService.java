package com.vela.school;

import com.vela.academy.PracticeSubmission;
import com.vela.academy.PracticeSubmissionRepository;
import com.vela.academy.ServiceLog;
import com.vela.academy.ServiceLogRepository;
import com.vela.academy.SkillGrade;
import com.vela.academy.SkillGradeRepository;
import com.vela.academy.StudentClassMemberRepository;
import com.vela.academy.StudentClassRepository;
import com.vela.entity.AuditCategory;
import com.vela.entity.AuditLog;
import com.vela.entity.ConsultationRecord;
import com.vela.entity.User;
import com.vela.leave.LeaveRequest;
import com.vela.leave.LeaveRequestRepository;
import com.vela.leave.StudentMentorRepository;
import com.vela.pro.PortfolioItem;
import com.vela.pro.PortfolioItemRepository;
import com.vela.repository.AuditLogRepository;
import com.vela.repository.ConsultationRecordRepository;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Everything about one student on one page: their place at the school (with its history), their instructor and
 * classes, practice and grades, services, consultations, leave, portfolio, and a log of every change to them.
 * Hours and the roadmap come from GET /school/students/{id}, which the page loads next to this.
 */
@Service
@RequiredArgsConstructor
public class StudentProfileService {

    private static final int RECENT = 8;

    private final EnrolmentService enrolments;
    private final UserRepository users;
    private final StudentMentorRepository mentors;
    private final StudentClassRepository classRepo;
    private final StudentClassMemberRepository classMembers;
    private final PracticeSubmissionRepository practice;
    private final SkillGradeRepository grades;
    private final ServiceLogRepository logs;
    private final ConsultationRecordRepository consultations;
    private final LeaveRequestRepository leave;
    private final PortfolioItemRepository portfolio;
    private final AuditLogRepository audit;
    private final AccessRules access;
    private final JsonMapper json;

    @Transactional(readOnly = true)
    public Map<String, Object> profile(Long studentId) {
        UserPrincipal p = access.current();
        User u = enrolments.visibleStudent(studentId);
        Long id = u.getUserId();
        // Staff see their own school's records (a student may have moved on to another school); the Admin, the current one.
        Long salon = EnrolmentService.viewSchool(p, u);
        java.util.function.Predicate<Long> here = rowSalon -> EnrolmentService.atSchool(rowSalon, salon, u);

        Map<String, Object> m = new LinkedHashMap<>(enrolments.detail(id));
        m.put("email", u.getEmail());
        m.put("phone", u.getPhone() == null ? null : Objects.toString(u.getCountryCode(), "+1") + " " + u.getPhone());
        m.put("avatarUrl", u.getAvatarUrl());
        m.put("joinedAt", u.getCreatedAt());
        m.put("salonId", salon);
        m.put("canSeeAccount", AccessRules.isAdmin(p) || AccessRules.can(p, Permission.TEAM_MANAGE));

        // Instructor and classes
        Long mentorId = mentors.findByStudentUserId(id).stream().filter(sm -> here.test(sm.getSalonId())).map(sm -> sm.getMentorUserId()).filter(Objects::nonNull).findFirst().orElse(null);
        if (mentorId != null) {
            User mu = users.findById(mentorId).orElse(null);
            m.put("mentor", mu == null ? null : Map.of("userId", mu.getUserId(), "fullName", Objects.toString(mu.getFullName(), ""),
                    "left", !MentorAssignService.teaches(mu, salon)));
        } else {
            m.put("mentor", null);
        }
        Map<Long, String> classNames = new HashMap<>();
        if (salon != null) classRepo.findBySalonIdOrderByNameAsc(salon).forEach(c -> classNames.put(c.getId(), c.getName()));
        m.put("classes", classMembers.findByStudentUserIdIn(List.of(id)).stream().map(cm -> classNames.get(cm.getClassId()))
                .filter(Objects::nonNull).sorted(String.CASE_INSENSITIVE_ORDER).toList());

        m.put("practice", practice(id, here));
        m.put("services", services(id, here));
        m.put("consultations", consultations(id, here));
        m.put("leave", leave(id, salon, here));
        m.put("portfolio", portfolio(id));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> history = (List<Map<String, Object>>) m.get("history");
        m.put("changes", changes(id, history, salon));
        return m;
    }

    private Map<String, Object> practice(Long id, java.util.function.Predicate<Long> here) {
        List<PracticeSubmission> subs = practice.findByStudentUserIdOrderByCreatedAtDesc(id).stream().filter(x -> here.test(x.getSalonId())).toList();
        List<Integer> marks = subs.stream().map(PracticeSubmission::getGrade).filter(Objects::nonNull).toList();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("submitted", subs.size());
        m.put("waiting", subs.stream().filter(s -> s.getStatus() == PracticeSubmission.Status.SUBMITTED).count());
        m.put("graded", subs.stream().filter(s -> s.getStatus() == PracticeSubmission.Status.GRADED).count());
        m.put("averageGrade", marks.isEmpty() ? null : Math.round(marks.stream().mapToInt(i -> i).average().orElse(0) * 10) / 10.0);
        m.put("recent", subs.stream().limit(RECENT).map(s -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", s.getId());
            r.put("title", s.getTitle());
            r.put("activity", s.getActivity());
            r.put("status", s.getStatus() == null ? null : s.getStatus().name());
            r.put("grade", s.getGrade());
            r.put("feedback", s.getFeedback());
            r.put("gradedByName", s.getGradedByName());
            r.put("at", s.getCreatedAt());
            return r;
        }).toList());
        List<SkillGrade> skills = new ArrayList<>(grades.findByStudentUserId(id).stream().filter(x -> here.test(x.getSalonId())).toList());
        skills.sort(Comparator.comparing(g -> Objects.toString(g.getService(), ""), String.CASE_INSENSITIVE_ORDER));
        m.put("skills", skills.stream().map(g -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("service", g.getService());
            r.put("level", g.getLevel());
            r.put("note", g.getNote());
            r.put("gradedByName", g.getGradedByName());
            r.put("at", g.getUpdatedAt());
            return r;
        }).toList());
        return m;
    }

    private Map<String, Object> services(Long id, java.util.function.Predicate<Long> here) {
        List<ServiceLog> all = logs.findByStudentUserIdOrderByPerformedOnDescIdDesc(id).stream().filter(x -> here.test(x.getSalonId())).toList();
        int confirmed = 0, onClients = 0;
        Map<String, Integer> byService = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (ServiceLog l : all) {
            if (l.getStatus() != ServiceLog.Status.CONFIRMED) continue;
            int q = l.getQuantity() == null ? 1 : l.getQuantity();
            confirmed += q;
            if (l.getSetting() == ServiceLog.Setting.CLIENT) onClients += q;
            byService.merge(Objects.toString(l.getService(), "Other"), q, Integer::sum);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("confirmed", confirmed);
        m.put("onClients", onClients);
        m.put("waiting", all.stream().filter(l -> l.getStatus() == ServiceLog.Status.PENDING).count());
        m.put("byService", byService.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .map(e -> Map.<String, Object>of("service", e.getKey(), "count", e.getValue())).toList());
        m.put("recent", all.stream().limit(RECENT).map(l -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", l.getId());
            r.put("service", l.getService());
            r.put("on", l.getPerformedOn());
            r.put("setting", l.getSetting() == null ? null : l.getSetting().name());
            r.put("count", l.getQuantity() == null ? 1 : l.getQuantity());
            r.put("status", l.getStatus() == null ? null : l.getStatus().name());
            return r;
        }).toList());
        return m;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> consultations(Long id, java.util.function.Predicate<Long> here) {
        List<ConsultationRecord> all = consultations.findTop200ByCreatedByUserIdOrStylistIdOrderByCreatedAtDesc(id, id).stream()
                .filter(x -> here.test(x.getSalonId())).toList();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", all.size());
        m.put("signed", all.stream().filter(r -> r.getSignedAt() != null).count());
        m.put("recent", all.stream().limit(RECENT).map(r -> {
            Map<String, Object> payload;
            try {
                payload = r.getPayload() == null ? Map.of() : json.readValue(r.getPayload(), Map.class);
            } catch (RuntimeException e) {
                payload = Map.of();
            }
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("id", r.getId());
            x.put("at", r.getSignedAt() != null ? r.getSignedAt() : r.getCreatedAt());
            x.put("clientName", payload.get("clientName"));
            Object services = payload.get("services");
            x.put("service", services instanceof List<?> l && !l.isEmpty()
                    ? String.join(" + ", l.stream().map(String::valueOf).toList()) : payload.get("service"));
            x.put("signed", r.getSignedAt() != null);
            x.put("supervision", r.getSupervisionStatus());
            x.put("practice", Boolean.TRUE.equals(payload.get("practice")));
            return x;
        }).toList());
        return m;
    }

    private Map<String, Object> leave(Long id, Long salon, java.util.function.Predicate<Long> here) {
        List<LeaveRequest> all = leave.findByUserIdOrderByStartDateDesc(id).stream().filter(x -> here.test(x.getSalonId())).toList();
        int year = LocalDate.now().getYear();
        long daysOff = all.stream().filter(l -> l.getStatus() == LeaveRequest.Status.APPROVED && l.getStartDate() != null && l.getEndDate() != null)
                .mapToLong(l -> {
                    LocalDate a = l.getStartDate().getYear() < year ? LocalDate.of(year, 1, 1) : l.getStartDate();
                    LocalDate b = l.getEndDate().getYear() > year ? LocalDate.of(year, 12, 31) : l.getEndDate();
                    return b.isBefore(a) ? 0 : ChronoUnit.DAYS.between(a, b) + 1;
                }).sum();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("daysOffThisYear", daysOff);
        m.put("waiting", all.stream().filter(l -> l.getStatus() == LeaveRequest.Status.PENDING).count());
        m.put("recent", all.stream().limit(RECENT).map(l -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", l.getId());
            r.put("type", l.getType() == null ? null : l.getType().name());
            r.put("from", l.getStartDate());
            r.put("to", l.getEndDate());
            r.put("status", l.getStatus() == null ? null : l.getStatus().name());
            r.put("reason", l.getReason());
            r.put("decidedByName", l.getDecidedByName());
            return r;
        }).toList());
        return m;
    }

    private Map<String, Object> portfolio(Long id) {
        List<PortfolioItem> all = portfolio.findByOwnerUserIdOrderByCreatedAtDesc(id);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", all.size());
        m.put("shared", all.stream().filter(i -> i.getVisibility() == PortfolioItem.Visibility.SHARED).count());
        m.put("recent", all.stream().limit(6).map(i -> {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", i.getId());
            r.put("title", i.getTitle());
            r.put("serviceName", i.getServiceName());
            r.put("category", i.getCategory() == null ? null : i.getCategory().name());
            r.put("shared", i.getVisibility() == PortfolioItem.Visibility.SHARED);
            r.put("at", i.getCreatedAt());
            return r;
        }).toList());
        return m;
    }

    /** Status changes from the enrolment history, and every other change to them from the audit log, newest first. */
    private List<Map<String, Object>> changes(Long id, List<Map<String, Object>> history, Long salon) {
        List<Map<String, Object>> out = new ArrayList<>();
        ZoneId zone = ZoneId.systemDefault();
        for (Map<String, Object> e : history) {
            Map<String, Object> r = new LinkedHashMap<>();
            Object at = e.get("at");
            r.put("at", at instanceof java.time.Instant i ? i : at instanceof LocalDateTime l ? l.atZone(zone).toInstant() : null);
            String from = Objects.toString(e.get("fromLabel"), null);
            r.put("what", from == null ? "Added as " + String.valueOf(e.get("toLabel")).toLowerCase(Locale.ROOT)
                    : "Status: " + from + " → " + e.get("toLabel"));
            r.put("note", e.get("reason"));
            r.put("byName", e.get("byName"));
            r.put("kind", "STATUS");
            out.add(r);
        }
        Specification<AuditLog> spec = (root, q, cb) -> cb.and(
                cb.equal(root.get("targetEntity"), "User"),
                cb.equal(root.get("targetId"), String.valueOf(id)),
                root.get("category").in(AuditCategory.AUTHENTICATION, AuditCategory.PERSONA_SWITCH).not());
        for (AuditLog a : audit.findAll(spec, PageRequest.of(0, 80, Sort.by(Sort.Direction.DESC, "createdAt"))).getContent()) {
            Map<String, Object> r = new LinkedHashMap<>();
            // The audit log keeps server-clock times; send them with their zone so every screen shows local time.
            r.put("at", a.getCreatedAt() == null ? null : a.getCreatedAt().atZone(zone).toInstant());
            r.put("what", a.getDescription());
            r.put("note", a.getDetails());
            r.put("byName", a.getActorName());
            r.put("kind", a.getAction());
            out.add(r);
        }
        out.sort(Comparator.comparing((Map<String, Object> r) -> (java.time.Instant) r.get("at"), Comparator.nullsLast(Comparator.reverseOrder())));
        return out.size() > 100 ? out.subList(0, 100) : out;
    }
}
