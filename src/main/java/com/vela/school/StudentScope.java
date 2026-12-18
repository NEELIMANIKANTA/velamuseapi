package com.vela.school;

import com.vela.entity.Role;
import com.vela.leave.StudentMentor;
import com.vela.leave.StudentMentorRepository;
import com.vela.roles.Permission;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Which students a staff member sees. By default everyone at the school sees every student. A school can switch on
 * "Instructors see only their own students": then instructors (stylist-based roles) see only the students they mentor,
 * unless their role may add and remove students. Directors, managers and the Admin always see everyone.
 * The floor (help requests, timers) stays school-wide so anyone can help.
 */
@Component
@RequiredArgsConstructor
public class StudentScope {

    private final SchoolSettingsRepository settings;
    private final StudentMentorRepository mentors;

    /** True when the school limits this viewer to their own students. */
    public boolean limited(UserPrincipal p, Long salonId) {
        if (p == null || salonId == null || AccessRules.isAdmin(p)) return false;
        if (p.getActiveRole() != Role.ROLE_STYLIST) return false;
        if (AccessRules.can(p, Permission.STUDENTS_MANAGE) || AccessRules.can(p, Permission.TEAM_MANAGE)) return false;
        return settings.findById(salonId).map(SchoolSettings::isOwnStudentsOnly).orElse(false);
    }

    /** The students this viewer mentors. */
    public Set<Long> mine(UserPrincipal p) {
        // Only at the school they're working in now (an instructor may teach at several).
        return mentors.findByMentorUserId(p.getUserId()).stream().filter(sm -> EnrolmentService.atSalon(sm.getSalonId(), p.getSalonId()))
                .map(StudentMentor::getStudentUserId).collect(Collectors.toSet());
    }

    /** The items whose student this viewer may see (all of them when the school isn't limited). */
    public <T> List<T> filter(UserPrincipal p, Long salonId, Collection<T> items, Function<T, Long> studentOf) {
        if (!limited(p, salonId)) return List.copyOf(items);
        Set<Long> own = mine(p);
        return items.stream().filter(x -> own.contains(studentOf.apply(x))).toList();
    }

    /** Stops a viewer opening a student who isn't theirs when the school is limited. */
    public void check(UserPrincipal p, Long salonId, Long studentId) {
        if (limited(p, salonId) && !mine(p).contains(studentId)) {
            throw new AccessDeniedException("This student isn't assigned to you. Your school shows instructors only their own students.");
        }
    }

    public boolean sees(UserPrincipal p, Long salonId, Long studentId) {
        return !limited(p, salonId) || mine(p).contains(studentId);
    }

}
