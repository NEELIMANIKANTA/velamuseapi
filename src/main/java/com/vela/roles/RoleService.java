package com.vela.roles;

import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Custom roles and who holds them.
 * <ul>
 *   <li><b>Admin</b>: roles for every salon (any built-in role, including Manager, e.g. "Director") and for one salon.</li>
 *   <li><b>Manager with "Manage roles"</b>: roles for their own salon built on Stylist or Student, using only
 *       permissions they hold themselves; they give roles to people they may manage.</li>
 *   <li>Deleting a role sends its people back to their built-in role's defaults.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class RoleService {

    static final int MAX_NAME = 60;
    static final int MAX_ROLES_PER_SALON = 30;

    private final CustomRoleRepository roles;
    private final UserCustomRoleRepository assignments;
    private final UserRepository users;
    private final PermissionResolver resolver;
    private final AccessRules access;
    private final StandardRoles standard;

    // ------------------------------------------------------------------ reading

    /** The list of permissions, for the role editor. */
    public List<Map<String, Object>> catalog() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Permission p : Permission.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", p.name());
            m.put("group", p.group());
            m.put("label", p.label());
            m.put("description", p.description());
            m.put("allowedFor", p.allowedFor().stream().map(Enum::name).sorted().toList());
            m.put("defaultFor", p.defaultFor().stream().map(Enum::name).sorted().toList());
            out.add(m);
        }
        return out;
    }

    /** What I may do, and the name of my custom role for each built-in role. */
    @Transactional(readOnly = true)
    public Map<String, Object> mine() {
        UserPrincipal p = access.current();
        User u = users.findById(p.getUserId()).orElseThrow(() -> new AccessDeniedException("Authentication required"));
        boolean admin = u.getRoles() != null && u.getRoles().contains(Role.ROLE_ADMIN);
        Map<String, Object> custom = new LinkedHashMap<>();
        CustomRole viewed = resolver.viewedCustomRole(u);
        if (!admin) {
            resolver.customRolesOf(u).forEach((base, r) -> custom.put(base.name(), Map.of("id", r.getId(), "name", r.getName())));
        } else if (viewed != null) {
            custom.put(viewed.getBaseRole().name(), Map.of("id", viewed.getId(), "name", viewed.getName()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("permissions", resolver.acting(u).stream().map(Enum::name).sorted().toList());
        out.put("customRoles", custom);
        if (admin) {
            // Every way an admin can look at the app: each built-in role they hold, then that role's named roles.
            List<CustomRole> named = resolver.viewableCustomRoles(u);
            List<Map<String, Object>> views = new ArrayList<>();
            for (Role r : List.of(Role.ROLE_ADMIN, Role.ROLE_MANAGER, Role.ROLE_STYLIST, Role.ROLE_STUDENT, Role.ROLE_CLIENT)) {
                if (!u.getRoles().contains(r)) continue;
                views.add(view(r, null));
                for (CustomRole c : named) if (c.getBaseRole() == r) views.add(view(r, c));
            }
            out.put("viewRoles", views);
            out.put("viewing", view(p.getActiveRole(), viewed));
        }
        return out;
    }

    private static Map<String, Object> view(Role role, CustomRole named) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role == null ? null : role.name());
        m.put("customRoleId", named == null ? null : named.getId());
        m.put("name", named == null ? null : named.getName());
        return m;
    }

    /** Roles a salon can use (its own and the admin's), with how many people hold each. */
    @Transactional(readOnly = true)
    public Map<String, Object> list(Long salonId) {
        UserPrincipal p = access.current();
        boolean admin = AccessRules.isAdmin(p);
        if (!admin && !AccessRules.can(p, Permission.ROLES_MANAGE) && !AccessRules.can(p, Permission.TEAM_MANAGE)) {
            throw new AccessDeniedException("Only people who manage the team can see roles");
        }
        Long salon = admin ? salonId : access.salonScope();
        standard.ensureFor(salon); // a school made (or switched to a school) after start-up
        List<CustomRole> list = admin && salon == null ? roles.findAllByOrderByBaseRoleAscNameAsc() : roles.visibleTo(salon);
        List<Map<String, Object>> rows = list.stream().map(r -> json(r, p)).toList();
        Map<String, Object> defaults = new LinkedHashMap<>();
        for (Role r : List.of(Role.ROLE_MANAGER, Role.ROLE_STYLIST, Role.ROLE_STUDENT)) {
            defaults.put(r.name(), PermissionResolver.defaults(r).stream().map(Enum::name).sorted().toList());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("salonId", salon);
        out.put("roles", rows);
        out.put("defaults", defaults);
        out.put("canEdit", admin || AccessRules.can(p, Permission.ROLES_MANAGE));
        return out;
    }

    /** Custom roles held by people in a salon: [{userId, baseRole, customRoleId, name}]. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> assignmentsIn(Long salonId) {
        UserPrincipal p = access.current();
        boolean admin = AccessRules.isAdmin(p);
        if (!admin && !AccessRules.can(p, Permission.ROLES_MANAGE) && !AccessRules.can(p, Permission.TEAM_MANAGE)) {
            throw new AccessDeniedException("Only people who manage the team can see roles");
        }
        Long salon = admin ? salonId : access.salonScope();
        if (salon == null) return List.of();
        Map<Long, CustomRole> byId = new HashMap<>();
        roles.visibleTo(salon).forEach(r -> byId.put(r.getId(), r));
        List<Map<String, Object>> out = new ArrayList<>();
        for (UserCustomRole a : assignments.inSalon(salon)) {
            CustomRole r = byId.get(a.getCustomRoleId());
            if (r == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", a.getUserId());
            m.put("baseRole", a.getBaseRole().name());
            m.put("customRoleId", r.getId());
            m.put("name", r.getName());
            out.add(m);
        }
        return out;
    }

    // ------------------------------------------------------------------ changing roles

    public record RoleInput(Long salonId, String name, String description, Role baseRole, List<String> permissions) {}

    @Transactional
    public Map<String, Object> create(RoleInput in) {
        UserPrincipal p = access.current();
        Long salon = scopeForNewRole(p, in.salonId());
        Role base = in.baseRole();
        CustomRole r = CustomRole.builder().salonId(salon).baseRole(base).createdByName(p.getFullName()).build();
        if (salon != null && roles.visibleTo(salon).stream().filter(x -> salon.equals(x.getSalonId())).count() >= MAX_ROLES_PER_SALON) {
            throw new IllegalArgumentException("A salon can have at most " + MAX_ROLES_PER_SALON + " roles");
        }
        apply(p, r, in, true);
        return json(roles.save(r), p);
    }

    @Transactional
    public Map<String, Object> update(Long id, RoleInput in) {
        UserPrincipal p = access.current();
        CustomRole r = editable(p, id);
        if (in.baseRole() != null && in.baseRole() != r.getBaseRole()) {
            throw new IllegalArgumentException("A role's base can't change. Make a new role instead.");
        }
        apply(p, r, in, false);
        return json(roles.save(r), p);
    }

    /** Deletes the role; its people go back to their built-in role's defaults. */
    @Transactional
    public void delete(Long id) {
        UserPrincipal p = access.current();
        CustomRole r = editable(p, id);
        if (r.getSystemKey() != null) {
            throw new IllegalArgumentException(r.getName() + " is a standard school role. You can change what it can do, but not delete it.");
        }
        assignments.deleteByCustomRoleId(r.getId());
        roles.delete(r);
    }

    private Long scopeForNewRole(UserPrincipal p, Long requestedSalon) {
        if (AccessRules.isAdmin(p)) return requestedSalon; // null = every salon
        if (!AccessRules.can(p, Permission.ROLES_MANAGE)) throw new AccessDeniedException("Your role doesn't allow managing roles");
        return access.salonScope();
    }

    private CustomRole editable(UserPrincipal p, Long id) {
        CustomRole r = roles.findById(id).orElseThrow(() -> new IllegalArgumentException("Role not found"));
        if (AccessRules.isAdmin(p)) return r;
        if (!AccessRules.can(p, Permission.ROLES_MANAGE)) throw new AccessDeniedException("Your role doesn't allow managing roles");
        if (r.getSalonId() == null) throw new AccessDeniedException("This role is set by Vela Muse for every salon. You can give it to people but not change it.");
        if (!Objects.equals(r.getSalonId(), access.salonScope())) throw new AccessDeniedException("This role belongs to another salon");
        if (r.getBaseRole() == Role.ROLE_MANAGER) throw new AccessDeniedException("Only an admin can change roles built on Manager");
        return r;
    }

    private void apply(UserPrincipal p, CustomRole r, RoleInput in, boolean isNew) {
        boolean admin = AccessRules.isAdmin(p);
        Role base = r.getBaseRole();
        if (base == null || !Permission.CUSTOMISABLE.contains(base)) {
            throw new IllegalArgumentException("Choose what the role is built on: Manager, Stylist or Student");
        }
        if (!admin && base == Role.ROLE_MANAGER) throw new AccessDeniedException("Only an admin can make roles built on Manager");

        if (isNew || in.name() != null) {
            String name = in.name() == null ? "" : in.name().trim().replaceAll("\\s+", " ");
            if (name.isEmpty()) throw new IllegalArgumentException("Give the role a name, for example Instructor");
            if (name.length() > MAX_NAME) throw new IllegalArgumentException("Keep the name under " + MAX_NAME + " characters");
            List<CustomRole> same = r.getSalonId() == null ? roles.findBySalonIdIsNullAndNameIgnoreCase(name)
                    : roles.findBySalonIdAndNameIgnoreCase(r.getSalonId(), name);
            if (same.stream().anyMatch(x -> !Objects.equals(x.getId(), r.getId()))) {
                throw new IllegalArgumentException("There is already a role called " + name);
            }
            r.setName(name);
        }
        if (in.description() != null) {
            String d = in.description().trim();
            r.setDescription(d.isEmpty() ? null : d.length() > 300 ? d.substring(0, 300) : d);
        }
        if (isNew || in.permissions() != null) {
            Set<Permission> wanted = EnumSet.noneOf(Permission.class);
            for (String key : in.permissions() != null ? in.permissions() : List.<String>of()) {
                Permission perm;
                try {
                    perm = Permission.valueOf(key);
                } catch (IllegalArgumentException | NullPointerException e) {
                    throw new IllegalArgumentException("Unknown permission: " + key);
                }
                if (!perm.allowedFor().contains(base)) {
                    throw new IllegalArgumentException("\"" + perm.label() + "\" can't be given to a role built on " + label(base));
                }
                if (!admin && !mayGrant(p, perm)) {
                    throw new AccessDeniedException("You can only give permissions you have yourself: " + perm.label().toLowerCase());
                }
                wanted.add(perm);
            }
            r.setPermissionSet(wanted);
        }
    }

    /** A manager may pass on what they can do; approving their own students' leave is part of approving every student's. */
    private static boolean mayGrant(UserPrincipal p, Permission perm) {
        if (AccessRules.can(p, perm)) return true;
        return perm == Permission.LEAVE_APPROVE_MENTEES && AccessRules.can(p, Permission.LEAVE_APPROVE_STUDENTS);
    }

    // ------------------------------------------------------------------ giving roles to people

    /** Gives (or with null takes away) the person's custom role for one of their built-in roles. */
    @Transactional
    public List<Map<String, Object>> assign(Long userId, Role baseRole, Long customRoleId) {
        UserPrincipal p = access.current();
        if (!AccessRules.isAdmin(p) && !AccessRules.can(p, Permission.ROLES_MANAGE)) {
            throw new AccessDeniedException("Your role doesn't allow giving roles");
        }
        User target = access.requireCanManage(userId);
        if (baseRole == null || !Permission.CUSTOMISABLE.contains(baseRole)) {
            throw new IllegalArgumentException("Say which of their roles this is for: Manager, Stylist or Student");
        }
        if (!target.hasRole(baseRole)) {
            throw new IllegalArgumentException(target.getFullName() + " isn't a " + label(baseRole).toLowerCase());
        }
        Optional<UserCustomRole> existing = assignments.findByUserIdAndBaseRole(userId, baseRole);
        if (customRoleId == null) {
            existing.ifPresent(assignments::delete);
        } else {
            CustomRole r = roles.findById(customRoleId).orElseThrow(() -> new IllegalArgumentException("Role not found"));
            if (r.getBaseRole() != baseRole) {
                throw new IllegalArgumentException(r.getName() + " is a " + label(r.getBaseRole()).toLowerCase() + " role");
            }
            Long targetSalon = target.getSalon() != null ? target.getSalon().getSalonId() : null;
            if (r.getSalonId() != null && !Objects.equals(r.getSalonId(), targetSalon)) {
                throw new IllegalArgumentException(r.getName() + " belongs to another salon");
            }
            UserCustomRole a = existing.orElseGet(() -> UserCustomRole.builder().userId(userId).baseRole(baseRole).build());
            a.setCustomRoleId(r.getId());
            a.setAssignedByName(p.getFullName());
            assignments.save(a);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (UserCustomRole a : assignments.findByUserId(userId)) {
            roles.findById(a.getCustomRoleId()).ifPresent(r -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("userId", userId);
                m.put("baseRole", a.getBaseRole().name());
                m.put("customRoleId", r.getId());
                m.put("name", r.getName());
                out.add(m);
            });
        }
        return out;
    }

    // ------------------------------------------------------------------ JSON

    static String label(Role r) {
        return switch (r) {
            case ROLE_MANAGER -> "Manager";
            case ROLE_STYLIST -> "Stylist";
            case ROLE_STUDENT -> "Student";
            case ROLE_ADMIN -> "Admin";
            case ROLE_CLIENT -> "Client";
        };
    }

    private Map<String, Object> json(CustomRole r, UserPrincipal p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("name", r.getName());
        m.put("description", r.getDescription());
        m.put("baseRole", r.getBaseRole().name());
        m.put("salonId", r.getSalonId());
        m.put("everySalon", r.getSalonId() == null);
        m.put("standard", r.getSystemKey());
        m.put("permissions", r.permissionSet().stream().map(Enum::name).sorted().toList());
        m.put("members", assignments.countByCustomRoleId(r.getId()));
        boolean editable;
        if (AccessRules.isAdmin(p)) editable = true;
        else editable = AccessRules.can(p, Permission.ROLES_MANAGE) && r.getSalonId() != null
                && Objects.equals(r.getSalonId(), p.getSalonId()) && r.getBaseRole() != Role.ROLE_MANAGER;
        m.put("editable", editable);
        m.put("createdByName", r.getCreatedByName());
        m.put("updatedAt", r.getUpdatedAt());
        return m;
    }
}
