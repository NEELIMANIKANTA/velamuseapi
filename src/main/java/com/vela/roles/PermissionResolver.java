package com.vela.roles;

import com.vela.entity.Role;
import com.vela.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Works out what a person may do: for each built-in role they hold, their custom role's permissions
 * (if they have one for it) or the built-in defaults, all added together. Admins may do everything.
 */
@Component
@RequiredArgsConstructor
public class PermissionResolver {

    private final CustomRoleRepository roles;
    private final UserCustomRoleRepository assignments;
    private final com.vela.repository.UserRepository users;
    private final com.vela.school.SchoolMembershipRepository memberships;

    /** The permissions a built-in role has when no custom role is given. */
    public static Set<Permission> defaults(Role role) {
        Set<Permission> out = EnumSet.noneOf(Permission.class);
        for (Permission p : Permission.values()) if (p.defaultFor().contains(role)) out.add(p);
        return out;
    }

    /** Only the permissions this built-in role may hold. */
    public static Set<Permission> allowed(Role role, Collection<Permission> wanted) {
        Set<Permission> out = EnumSet.noneOf(Permission.class);
        for (Permission p : wanted) if (p.allowedFor().contains(role)) out.add(p);
        return out;
    }

    /** Custom role per built-in role, only for built-in roles the person still holds. */
    public Map<Role, CustomRole> customRolesOf(User user) {
        Map<Role, CustomRole> out = new EnumMap<>(Role.class);
        if (user == null || user.getUserId() == null) return out;
        Set<Role> held = user.getRoles() != null ? user.getRoles() : Set.of();
        for (UserCustomRole a : assignments.findByUserId(user.getUserId())) {
            if (!held.contains(a.getBaseRole())) continue;
            roles.findById(a.getCustomRoleId())
                    .filter(r -> r.getBaseRole() == a.getBaseRole())
                    .ifPresent(r -> out.put(a.getBaseRole(), r));
        }
        return out;
    }

    /**
     * An admin who has switched to another role uses the app as that role alone, so they see exactly what a person
     * with that role sees. Returns that role; null for everyone else, and for an admin in the Admin view.
     */
    public static Role viewAs(User user) {
        if (user == null || user.getRoles() == null || !user.getRoles().contains(Role.ROLE_ADMIN)) return null;
        Role active = user.getActiveRole();
        if (active == null || active == Role.ROLE_ADMIN || !user.getRoles().contains(active)) return null;
        // Staff roles work inside one business: an admin who belongs to none keeps the admin's reach.
        if (active != Role.ROLE_CLIENT && user.getSalon() == null) return null;
        return active;
    }

    /** The named role an admin is viewing as (for example "Instructor"); null for the plain built-in role. */
    public CustomRole viewedCustomRole(User user) {
        Role view = viewAs(user);
        if (view == null || user.getActiveCustomRoleId() == null) return null;
        Long salon = user.getSalon() == null ? null : user.getSalon().getSalonId();
        return roles.findById(user.getActiveCustomRoleId())
                .filter(r -> r.getBaseRole() == view && (r.getSalonId() == null || r.getSalonId().equals(salon)))
                .orElse(null);
    }

    /** Named roles an admin can view as: their business's (and the platform-wide ones) for the built-in roles they hold. */
    public List<CustomRole> viewableCustomRoles(User user) {
        if (user == null || user.getRoles() == null || !user.getRoles().contains(Role.ROLE_ADMIN)) return List.of();
        Long salon = user.getSalon() == null ? null : user.getSalon().getSalonId();
        List<CustomRole> list = salon == null ? roles.platformWide() : roles.visibleTo(salon);
        return list.stream().filter(r -> r.getBaseRole() != Role.ROLE_ADMIN && user.getRoles().contains(r.getBaseRole())).toList();
    }

    /**
     * What the signed-in person may do right now. The same as {@link #effective} for everyone except an admin
     * viewing as another role, who gets only that role's permissions. Use {@link #effective} when asking what
     * some other person is allowed to do.
     */
    public Set<Permission> acting(User user) {
        Role view = viewAs(user);
        if (view == null) return effective(user);
        CustomRole c = viewedCustomRole(user);
        return c != null ? allowed(view, c.permissionSet()) : defaults(view);
    }

    public Set<Permission> effective(User user) {
        Set<Permission> out = EnumSet.noneOf(Permission.class);
        if (user == null || user.getRoles() == null) return out;
        if (user.getRoles().contains(Role.ROLE_ADMIN)) return EnumSet.allOf(Permission.class);
        Map<Role, CustomRole> custom = customRolesOf(user);
        for (Role r : user.getRoles()) {
            CustomRole c = custom.get(r);
            out.addAll(c != null ? allowed(r, c.permissionSet()) : defaults(r));
        }
        return out;
    }

    /** What the person may do at a school: as now when it's their current school, else from their place there. */
    public Set<Permission> effectiveAt(User user, Long salonId) {
        if (user == null) return EnumSet.noneOf(Permission.class);
        Long current = user.getSalon() == null ? null : user.getSalon().getSalonId();
        if (salonId == null || salonId.equals(current) || user.getRoles().contains(Role.ROLE_ADMIN)) return effective(user);
        Set<Permission> out = EnumSet.noneOf(Permission.class);
        var m = memberships.findByUserIdAndSalonId(user.getUserId(), salonId).orElse(null);
        if (m == null || m.getStatus() != com.vela.school.SchoolMembership.Status.ACTIVE) return out;
        Map<Role, Long> custom = new EnumMap<>(Role.class);
        String cr = m.getCustomRoles();
        if (cr != null) for (String part : cr.split(",")) {
            String[] kv = part.split("=");
            try {
                if (kv.length == 2) custom.put(Role.valueOf(kv[0].trim()), Long.valueOf(kv[1].trim()));
            } catch (IllegalArgumentException ignored) {
            }
        }
        for (Role r : m.getRoles()) {
            CustomRole c = custom.containsKey(r) ? roles.findById(custom.get(r)).filter(x -> x.getBaseRole() == r).orElse(null) : null;
            out.addAll(c != null ? allowed(r, c.permissionSet()) : defaults(r));
        }
        return out;
    }

    /** Active managers and stylists of a salon who hold the permission (for telling the right people about work). */
    public List<User> staffWith(Long salonId, Permission perm) {
        Map<Long, User> out = new LinkedHashMap<>();
        if (salonId == null) return List.of();
        for (Role r : List.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST)) {
            for (User u : users.findBySalonIdAndRole(salonId, r)) {
                if (u.isActive() && !out.containsKey(u.getUserId()) && effectiveAt(u, salonId).contains(perm)) out.put(u.getUserId(), u);
            }
        }
        return new ArrayList<>(out.values());
    }
}
