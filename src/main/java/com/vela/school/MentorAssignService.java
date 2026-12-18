package com.vela.school;

import com.vela.academy.StudentClass;
import com.vela.academy.StudentClassMember;
import com.vela.academy.StudentClassMemberRepository;
import com.vela.academy.StudentClassRepository;
import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.leave.StudentMentor;
import com.vela.leave.StudentMentorRepository;
import com.vela.notify.Notifier;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.roles.PermissionResolver;
import com.vela.roles.StandardRoles;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Putting students with an instructor (their mentor) and in classes, one or many at a time, and moving an
 * instructor's students to someone else. When an instructor stops teaching at the school (switched off, moved,
 * no longer a stylist, account deleted) their students show as needing a new instructor and the people who
 * assign instructors are told.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MentorAssignService {

    static final int MAX_AT_ONCE = 500;

    private final UserRepository users;
    private final StudentMentorRepository mentors;
    private final StudentClassRepository classes;
    private final StudentClassMemberRepository members;
    private final AccessRules access;
    private final PermissionResolver permissions;
    private final Notifier notifier;
    private final com.vela.service.AuditLogService audit;

    // ------------------------------------------------------------------ who may

    private static boolean mayMentor(UserPrincipal p) {
        return AccessRules.isAdmin(p) || AccessRules.can(p, Permission.MENTORS_ASSIGN);
    }

    private static boolean mayClass(UserPrincipal p) {
        return AccessRules.isAdmin(p) || AccessRules.can(p, Permission.LESSONS_MANAGE);
    }

    private static Long schoolOf(UserPrincipal p, Long salonId) {
        Long salon = AccessRules.isAdmin(p) && salonId != null ? salonId : p.getSalonId();
        if (salon == null) throw new IllegalArgumentException("Pick a school first");
        return salon;
    }

    static Long salonOf(User u) {
        return u.getSalon() != null ? u.getSalon().getSalonId() : null;
    }

    /** Still teaches at this school: switched on, a stylist, and at the same school. */
    public static boolean teaches(User m, Long salon) {
        if (m == null || !m.isActive() || salon == null) return false;
        if (Objects.equals(salonOf(m), salon)) return m.hasRole(Role.ROLE_STYLIST);
        return MembershipService.holdsElsewhere(m, salon, Role.ROLE_STYLIST); // they teach here but work in another school now
    }

    static String word(Salon s) {
        return StandardRoles.isSchool(s) ? "instructor" : "mentor";
    }

    private String word(Long salon) {
        return users.findBySalonIdAndRole(salon, Role.ROLE_STUDENT).stream().findFirst()
                .map(u -> word(u.getSalon())).orElse("instructor");
    }

    // ------------------------------------------------------------------ choices

    /** The instructors and classes to choose from, and instructors who left but still have students. */
    @Transactional(readOnly = true)
    public Map<String, Object> options(Long salonId) {
        UserPrincipal p = access.current();
        if (!mayMentor(p) && !mayClass(p)) throw new AccessDeniedException("Your role doesn't allow assigning students");
        Long salon = schoolOf(p, salonId);
        Map<Long, Long> count = mentors.findBySalonId(salon).stream()
                .collect(Collectors.groupingBy(StudentMentor::getMentorUserId, Collectors.counting()));
        List<Map<String, Object>> teach = new ArrayList<>();
        for (User u : users.findBySalonIdAndRole(salon, Role.ROLE_STYLIST)) {
            if (!teaches(u, salon)) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", u.getUserId());
            m.put("fullName", u.getFullName());
            m.put("students", count.getOrDefault(u.getUserId(), 0L));
            teach.add(m);
        }
        teach.sort(Comparator.comparing(m -> m.get("fullName").toString(), String.CASE_INSENSITIVE_ORDER));
        List<Map<String, Object>> left = new ArrayList<>();
        Set<Long> gone = new HashSet<>(count.keySet());
        teach.forEach(m -> gone.remove((Long) m.get("userId")));
        if (!gone.isEmpty()) {
            for (User u : users.findAllById(gone)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("userId", u.getUserId());
                m.put("fullName", u.getFullName());
                m.put("students", count.getOrDefault(u.getUserId(), 0L));
                left.add(m);
            }
        }
        Map<Long, Long> size = new HashMap<>();
        List<StudentClass> list = classes.findBySalonIdOrderByNameAsc(salon);
        if (!list.isEmpty()) {
            members.findByClassIdIn(list.stream().map(StudentClass::getId).toList())
                    .forEach(x -> size.merge(x.getClassId(), 1L, Long::sum));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("salonId", salon);
        out.put("instructors", teach);
        out.put("left", left);
        out.put("classes", list.stream().map(c -> Map.<String, Object>of("id", c.getId(), "name", c.getName(),
                "students", size.getOrDefault(c.getId(), 0L))).toList());
        out.put("canMentor", mayMentor(p));
        out.put("canClasses", mayClass(p));
        return out;
    }

    // ------------------------------------------------------------------ assign one or many

    public record AssignInput(Long salonId, List<Long> studentIds, Long mentorUserId, Boolean clearMentor,
                              List<Long> addClassIds, List<Long> removeClassIds) {}

    @Transactional
    public Map<String, Object> assign(AssignInput in) {
        UserPrincipal p = access.current();
        Long salon = schoolOf(p, in.salonId());
        boolean setMentor = in.mentorUserId() != null, clear = Boolean.TRUE.equals(in.clearMentor());
        List<Long> add = in.addClassIds() == null ? List.of() : in.addClassIds().stream().filter(Objects::nonNull).distinct().toList();
        List<Long> remove = in.removeClassIds() == null ? List.of() : in.removeClassIds().stream().filter(Objects::nonNull).distinct().toList();
        if (setMentor && clear) throw new IllegalArgumentException("Choose an instructor or no instructor, not both");
        if (!setMentor && !clear && add.isEmpty() && remove.isEmpty()) throw new IllegalArgumentException("Choose what to change");
        if ((setMentor || clear) && !mayMentor(p)) throw new AccessDeniedException("Your role doesn't allow assigning instructors");
        if ((!add.isEmpty() || !remove.isEmpty()) && !mayClass(p)) throw new AccessDeniedException("Your role doesn't allow changing classes");
        if (!Collections.disjoint(add, remove)) throw new IllegalArgumentException("A class can't be added and removed at once");

        List<Long> ids = in.studentIds() == null ? List.of() : in.studentIds().stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) throw new IllegalArgumentException("Pick at least one student");
        if (ids.size() > MAX_AT_ONCE) throw new IllegalArgumentException("Change up to " + MAX_AT_ONCE + " students at a time");
        Map<Long, User> byId = users.findAllById(ids).stream().collect(Collectors.toMap(User::getUserId, u -> u));
        List<User> students = new ArrayList<>();
        for (Long id : ids) {
            User s = byId.get(id);
            if (s == null) throw new IllegalArgumentException("Student not found");
            if (!s.hasRole(Role.ROLE_STUDENT)) throw new IllegalArgumentException(s.getFullName() + " is not a student");
            if (!Objects.equals(salonOf(s), salon)) throw new AccessDeniedException(s.getFullName() + " is at another school");
            students.add(s);
        }

        User mentor = null;
        if (setMentor) {
            mentor = users.findById(in.mentorUserId()).orElseThrow(() -> new IllegalArgumentException("Instructor not found"));
            if (!teaches(mentor, salon)) throw new IllegalArgumentException(mentor.getFullName() + " doesn't teach at this school");
        }
        Map<Long, StudentClass> cls = new HashMap<>();
        for (Long cid : concat(add, remove)) {
            StudentClass c = classes.findById(cid).orElseThrow(() -> new IllegalArgumentException("Class not found"));
            if (!Objects.equals(c.getSalonId(), salon)) throw new AccessDeniedException("That class belongs to another school");
            cls.put(cid, c);
        }

        int mentorChanged = 0, joined = 0, leftClass = 0;
        List<User> newlyMine = new ArrayList<>();
        String w0 = students.isEmpty() ? "instructor" : word(students.get(0).getSalon());
        for (User s : students) {
            Long sid = s.getUserId();
            List<String> changed = new ArrayList<>();
            if (setMentor) {
                StudentMentor sm = mentors.findById(sid).orElse(null);
                if (sm == null || !Objects.equals(sm.getMentorUserId(), mentor.getUserId())) {
                    if (sm == null) sm = StudentMentor.builder().studentUserId(sid).build();
                    sm.setMentorUserId(mentor.getUserId());
                    sm.setSalonId(salon);
                    sm.setAssignedByName(p.getFullName());
                    mentors.save(sm);
                    mentorChanged++;
                    newlyMine.add(s);
                    changed.add(cap(w0) + " set to " + mentor.getFullName());
                }
            } else if (clear && mentors.existsById(sid)) {
                mentors.deleteById(sid);
                mentorChanged++;
                changed.add(cap(w0) + " removed");
            }
            List<Long> joinedNow = new ArrayList<>(), leftNow = new ArrayList<>();
            for (Long cid : add) {
                if (!members.existsByClassIdAndStudentUserId(cid, sid)) {
                    members.save(StudentClassMember.builder().classId(cid).studentUserId(sid).build());
                    joined++;
                    joinedNow.add(cid);
                }
            }
            for (Long cid : remove) {
                long n = members.deleteByClassIdAndStudentUserId(cid, sid);
                leftClass += (int) n;
                if (n > 0) leftNow.add(cid);
            }
            if (!joinedNow.isEmpty()) changed.add("Added to " + names(joinedNow, cls));
            if (!leftNow.isEmpty()) changed.add("Taken out of " + names(leftNow, cls));
            if (!changed.isEmpty()) record(p, s, String.join(". ", changed));
        }

        String w = students.isEmpty() ? "instructor" : word(students.get(0).getSalon());
        if (mentor != null && !newlyMine.isEmpty() && !Objects.equals(mentor.getUserId(), p.getUserId())) {
            String names = newlyMine.size() <= 3 ? newlyMine.stream().map(User::getFullName).collect(Collectors.joining(", "))
                    : newlyMine.size() + " students";
            notifier.inbox(mentor.getUserId(), "SCHOOL", newlyMine.size() == 1 ? "A student is now yours" : newlyMine.size() + " students are now yours",
                    p.getFullName() + " made you the " + w + " of " + names + ".", "/app/students");
        }
        if (mentor != null) {
            for (User s : newlyMine) {
                notifier.inbox(s.getUserId(), "SCHOOL", "Your " + w, mentor.getFullName() + " is now your " + w + ".", "/app/academy");
            }
        }

        List<String> said = new ArrayList<>();
        if (setMentor) said.add(mentorChanged == 0 ? "Everyone already had " + mentor.getFullName()
                : plural(mentorChanged, "student") + " now with " + mentor.getFullName());
        if (clear) said.add(mentorChanged == 0 ? "No one had an " + w : plural(mentorChanged, "student") + " no longer with an " + w);
        if (!add.isEmpty()) said.add(joined == 0 ? "Already in " + names(add, cls) : plural(joined, "place") + " added in " + names(add, cls));
        if (!remove.isEmpty()) said.add(leftClass == 0 ? "No one was in " + names(remove, cls) : plural(leftClass, "place") + " removed from " + names(remove, cls));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("students", students.size());
        out.put("mentorChanged", mentorChanged);
        out.put("joined", joined);
        out.put("left", leftClass);
        out.put("message", String.join(". ", said) + ".");
        return out;
    }

    /** A line in the student's change log (their page shows it). */
    private void record(UserPrincipal p, User s, String what) {
        try {
            audit.log(com.vela.entity.AuditOperationType.UPDATE, com.vela.entity.AuditCategory.USER_MANAGEMENT, "STUDENT_ASSIGNED", what,
                    p.getUserId(), p.getEmail(), p.getFullName(), p.getActiveRole() == null ? null : p.getActiveRole().name(),
                    "User", String.valueOf(s.getUserId()), s.getFullName(), null, null, true);
        } catch (RuntimeException ignored) {
            // The change itself is saved; a missing log line must not undo it.
        }
    }

    private static String cap(String w) {
        return w.isEmpty() ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1);
    }

    // ------------------------------------------------------------------ move all of one instructor's students

    public record MoveInput(Long salonId, Long fromUserId, Long toUserId) {}

    @Transactional
    public Map<String, Object> move(MoveInput in) {
        UserPrincipal p = access.current();
        if (!mayMentor(p)) throw new AccessDeniedException("Your role doesn't allow assigning instructors");
        Long salon = schoolOf(p, in.salonId());
        if (in.fromUserId() == null) throw new IllegalArgumentException("Choose whose students to move");
        if (Objects.equals(in.fromUserId(), in.toUserId())) throw new IllegalArgumentException("Choose a different instructor");
        List<StudentMentor> theirs = mentors.findByMentorUserId(in.fromUserId()).stream()
                .filter(sm -> Objects.equals(sm.getSalonId(), salon)).toList();
        List<Long> ids = theirs.stream().map(StudentMentor::getStudentUserId).toList();
        if (ids.isEmpty()) {
            return Map.of("moved", 0, "message", "There are no students to move.");
        }
        Map<String, Object> r = assign(new AssignInput(salon, ids, in.toUserId(), in.toUserId() == null, null, null));
        Map<String, Object> out = new LinkedHashMap<>(r);
        out.put("moved", ids.size());
        return out;
    }

    // ------------------------------------------------------------------ an instructor leaves

    /** Schools where this person has students and still teaches. Take it before a change, pass it to {@link #afterChange}. */
    public Set<Long> teachingAt(User u) {
        if (u == null || u.getUserId() == null) return Set.of();
        return mentors.findByMentorUserId(u.getUserId()).stream().map(StudentMentor::getSalonId)
                .filter(Objects::nonNull).filter(s -> teaches(u, s)).collect(Collectors.toSet());
    }

    /** After someone was switched off, moved, or lost the stylist role: tell each school they left. */
    public void afterChange(User u, Set<Long> before) {
        if (before == null || before.isEmpty()) return;
        for (Long salon : before) {
            if (teaches(u, salon)) continue;
            long n = mentors.findByMentorUserId(u.getUserId()).stream().filter(sm -> Objects.equals(sm.getSalonId(), salon)).count();
            tellLeft(salon, u, n);
        }
    }

    /** Before an account is deleted (its instructor links go with it). */
    public void beforeDelete(User u) {
        for (Long salon : teachingAt(u)) {
            long n = mentors.findByMentorUserId(u.getUserId()).stream().filter(sm -> Objects.equals(sm.getSalonId(), salon)).count();
            tellLeft(salon, u, n);
        }
    }

    private void tellLeft(Long salon, User u, long n) {
        if (n <= 0) return;
        try {
            String w = word(salon);
            String title = (n == 1 ? "1 student needs" : n + " students need") + " a new " + w;
            String body = Objects.toString(u.getFullName(), "An " + w) + " no longer teaches at the school. Choose a new " + w
                    + " for " + (n == 1 ? "their student" : "their " + n + " students") + " on the Students page.";
            for (User m : permissions.staffWith(salon, Permission.MENTORS_ASSIGN)) {
                if (!Objects.equals(m.getUserId(), u.getUserId())) notifier.inbox(m.getUserId(), "SCHOOL", title, body, "/app/students?mentor=LEFT");
            }
            log.info("{} left school {} with {} students to reassign", u.getUserId(), salon, n);
        } catch (RuntimeException e) {
            log.warn("Could not tell school {} about students to reassign: {}", salon, e.getMessage());
        }
    }

    // ------------------------------------------------------------------ helpers

    private static List<Long> concat(List<Long> a, List<Long> b) {
        List<Long> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private static String names(List<Long> ids, Map<Long, StudentClass> cls) {
        return ids.stream().map(id -> cls.get(id).getName()).collect(Collectors.joining(", "));
    }

    static String plural(int n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }
}
