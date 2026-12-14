package com.vela.security;

import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Who may manage whom. One place for the role matrix:
 * <ul>
 *   <li><b>Admin</b>: every salon, every role.</li>
 *   <li><b>Manager</b>: only users in their own salon, and only client / student / stylist.
 *       Cannot create, edit, deactivate or promote managers or admins.</li>
 *   <li>Nobody can delete or deactivate their own account through user management.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class AccessRules {

    /** Roles a manager may give out. Manager and admin come only from an admin. */
    public static final Set<Role> MANAGER_ASSIGNABLE = Set.of(Role.ROLE_CLIENT, Role.ROLE_STUDENT, Role.ROLE_STYLIST);

    private final UserRepository userRepository;

    public UserPrincipal current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof UserPrincipal p)) {
            throw new AccessDeniedException("Authentication required");
        }
        return p;
    }

    public static boolean has(UserPrincipal p, Role role) {
        return p.getAuthorities().stream().anyMatch(a -> role.name().equals(a.getAuthority()));
    }

    public static boolean isAdmin(UserPrincipal p) {
        return has(p, Role.ROLE_ADMIN);
    }

    /** Admins may do everything; everyone else needs the permission from their role. */
    public static boolean can(UserPrincipal p, com.vela.roles.Permission permission) {
        return isAdmin(p) || p.getPermissions().contains(permission);
    }

    public void require(com.vela.roles.Permission permission) {
        if (!can(current(), permission)) {
            throw new AccessDeniedException("Your role doesn't allow this: " + permission.label().toLowerCase());
        }
    }

    /** A student with no stylist / manager / admin role: needs a supervisor's approval. */
    public static boolean isStudentOnly(UserPrincipal p) {
        return has(p, Role.ROLE_STUDENT)
                && !has(p, Role.ROLE_STYLIST) && !has(p, Role.ROLE_MANAGER) && !has(p, Role.ROLE_ADMIN);
    }

    /**
     * Salon the caller is limited to: null for admins (all salons), otherwise their own salon.
     * A manager with no salon gets nothing.
     */
    public Long salonScope() {
        UserPrincipal p = current();
        if (isAdmin(p)) return null;
        if (p.getSalonId() == null) {
            throw new AccessDeniedException("Your account is not linked to a salon. Ask an admin to assign one.");
        }
        return p.getSalonId();
    }

    /** Admin: any salon. Manager: only their own. */
    public void requireSalonAccess(Long salonId) {
        Long scope = salonScope();
        if (scope != null && !scope.equals(salonId)) {
            throw new AccessDeniedException("You can only manage your own salon");
        }
    }

    /** Throws unless the caller may hand out every role in {@code roles}. */
    public void requireAssignable(Collection<Role> roles) {
        if (roles == null || roles.isEmpty()) return;
        UserPrincipal p = current();
        if (isAdmin(p)) return;
        if (!MANAGER_ASSIGNABLE.containsAll(roles)) {
            throw new AccessDeniedException("Only an admin can give the manager or admin role");
        }
    }

    /** Loads the target user and throws unless the caller may manage them. */
    public User requireCanManage(Long targetUserId) {
        UserPrincipal p = current();
        User target = userRepository.findById(targetUserId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + targetUserId));
        if (isAdmin(p)) return target;

        Long targetSalon = target.getSalon() != null ? target.getSalon().getSalonId() : null;
        if (!Objects.equals(targetSalon, salonScope())) {
            throw new AccessDeniedException("This user belongs to another salon");
        }
        Set<Role> targetRoles = target.getRoles() != null ? target.getRoles() : Set.of();
        if (!MANAGER_ASSIGNABLE.containsAll(targetRoles)) {
            throw new AccessDeniedException("Only an admin can manage manager or admin accounts");
        }
        return target;
    }

    /** Can view (not change) this user: admins anyone, managers anyone in their salon, everyone themselves. */
    public void requireCanView(Long targetUserId) {
        UserPrincipal p = current();
        if (isAdmin(p) || Objects.equals(p.getUserId(), targetUserId)) return;
        User target = userRepository.findById(targetUserId)
                .orElseThrow(() -> new IllegalArgumentException("User not found with ID: " + targetUserId));
        Long targetSalon = target.getSalon() != null ? target.getSalon().getSalonId() : null;
        if (!Objects.equals(targetSalon, salonScope())) {
            throw new AccessDeniedException("This user belongs to another salon");
        }
    }

    public void requireNotSelf(Long targetUserId, String action) {
        if (Objects.equals(current().getUserId(), targetUserId)) {
            throw new AccessDeniedException("You can't " + action + " your own account");
        }
    }

    /** Roles a create request asks for, using the same defaults as the service (CLIENT). */
    public static Set<Role> requestedRoles(Role single, Set<Role> many) {
        if (many != null && !many.isEmpty()) return many;
        if (single != null) return Set.of(single);
        return Set.of(Role.ROLE_CLIENT);
    }
}
