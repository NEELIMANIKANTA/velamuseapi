package com.vela.roles;

import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** An admin who switches to another role uses the app as that role alone. */
class ViewAsTest {

    private static User user(Role active, boolean inBusiness, Role... held) {
        User u = new User();
        u.setUserId(7L);
        u.setEmail("someone@example.test");
        u.setFullName("Someone");
        u.setRoles(new HashSet<>(Set.of(held)));
        u.setActiveRole(active);
        if (inBusiness) {
            Salon s = new Salon();
            s.setSalonId(3L);
            u.setSalon(s);
        }
        return u;
    }

    @Test
    void adminInAdminViewStaysAdmin() {
        User u = user(Role.ROLE_ADMIN, true, Role.ROLE_ADMIN, Role.ROLE_MANAGER, Role.ROLE_STYLIST);
        assertNull(PermissionResolver.viewAs(u));
        assertTrue(AccessRules.isAdmin(new UserPrincipal(u, EnumSet.allOf(Permission.class), PermissionResolver.viewAs(u))));
    }

    @Test
    void adminViewingAsStylistIsOnlyAStylist() {
        User u = user(Role.ROLE_STYLIST, true, Role.ROLE_ADMIN, Role.ROLE_MANAGER, Role.ROLE_STYLIST);
        assertEquals(Role.ROLE_STYLIST, PermissionResolver.viewAs(u));
        UserPrincipal p = new UserPrincipal(u, PermissionResolver.defaults(Role.ROLE_STYLIST), PermissionResolver.viewAs(u));
        assertFalse(AccessRules.isAdmin(p));
        assertFalse(AccessRules.has(p, Role.ROLE_MANAGER));
        assertTrue(AccessRules.has(p, Role.ROLE_STYLIST));
        assertFalse(AccessRules.can(p, Permission.TEAM_MANAGE));
        assertTrue(AccessRules.can(p, Permission.CONSULT_APPROVE));
    }

    @Test
    void peopleWhoAreNotAdminsKeepEveryRoleTheyHold() {
        User u = user(Role.ROLE_STYLIST, true, Role.ROLE_MANAGER, Role.ROLE_STYLIST);
        assertNull(PermissionResolver.viewAs(u));
        assertTrue(AccessRules.has(new UserPrincipal(u, Set.of(), PermissionResolver.viewAs(u)), Role.ROLE_MANAGER));
    }

    @Test
    void adminWithNoBusinessKeepsAdminReachInStaffViews() {
        User u = user(Role.ROLE_MANAGER, false, Role.ROLE_ADMIN, Role.ROLE_MANAGER, Role.ROLE_CLIENT);
        assertNull(PermissionResolver.viewAs(u));
        u.setActiveRole(Role.ROLE_CLIENT);
        assertEquals(Role.ROLE_CLIENT, PermissionResolver.viewAs(u));
    }

    @Test
    void aRoleTheAdminDoesNotHoldIsIgnored() {
        User u = user(Role.ROLE_STUDENT, true, Role.ROLE_ADMIN, Role.ROLE_MANAGER);
        assertNull(PermissionResolver.viewAs(u));
    }
}
