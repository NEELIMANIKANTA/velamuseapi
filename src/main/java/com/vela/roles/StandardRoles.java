package com.vela.roles;

import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.repository.SalonRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Set;

/**
 * Every school (ACADEMY or HYBRID salon) gets its own "School Director" and "Instructor" roles, so it
 * can give people those roles straight away and change what each may do for that school only.
 * <ul>
 *   <li>School Director: built on Manager, everything a manager may do (leave for staff and students included).</li>
 *   <li>Instructor: built on Stylist; lessons, grading and consultation approvals, but no leave approval,
 *       because at a school the director approves leave.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StandardRoles {

    public static final String DIRECTOR = "SCHOOL_DIRECTOR";
    public static final String INSTRUCTOR = "INSTRUCTOR";

    private final CustomRoleRepository roles;
    private final SalonRepository salons;

    public static boolean isSchool(Salon s) {
        String t = s != null ? s.getSalonType() : null;
        return "ACADEMY".equalsIgnoreCase(t) || "HYBRID".equalsIgnoreCase(t);
    }

    public static Set<Permission> instructorDefaults() {
        return EnumSet.of(Permission.LEAVE_VIEW, Permission.CONSULT_APPROVE, Permission.LESSONS_MANAGE, Permission.PRACTICE_GRADE,
                Permission.FLOOR_HELP);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStart() {
        try {
            salons.findAll().forEach(this::ensureFor);
        } catch (RuntimeException e) {
            log.warn("Could not prepare the school roles: {}", e.getMessage());
        }
    }

    public void ensureFor(Long salonId) {
        if (salonId != null) salons.findById(salonId).ifPresent(this::ensureFor);
    }

    /** Makes the two roles for a school if they are missing. Salons that aren't schools get nothing. */
    public void ensureFor(Salon s) {
        if (!isSchool(s)) return;
        make(s.getSalonId(), DIRECTOR, "School Director",
                "Runs the school: approves all leave, manages the team and roles, and sees analytics and settings.",
                Role.ROLE_MANAGER, PermissionResolver.defaults(Role.ROLE_MANAGER));
        make(s.getSalonId(), INSTRUCTOR, "Instructor",
                "Teaches students: lessons, grading, consultation approvals and help requests on the floor. Their leave goes to the School Director.",
                Role.ROLE_STYLIST, instructorDefaults());
    }

    private void make(Long salonId, String key, String name, String description, Role base, Set<Permission> perms) {
        if (roles.findFirstBySalonIdAndSystemKey(salonId, key).isPresent()) return;
        var sameName = roles.findBySalonIdAndNameIgnoreCase(salonId, name);
        if (!sameName.isEmpty()) {
            // The school already made a role with this name: adopt it if it is built on the same role.
            CustomRole r = sameName.get(0);
            if (r.getBaseRole() == base && r.getSystemKey() == null) {
                r.setSystemKey(key);
                roles.save(r);
            }
            return;
        }
        CustomRole r = CustomRole.builder().salonId(salonId).systemKey(key).name(name).description(description)
                .baseRole(base).createdByName("Vela Muse").build();
        r.setPermissionSet(perms);
        roles.save(r);
    }
}
