package com.vela.security;

import com.vela.entity.Role;
import com.vela.entity.User;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.Set;

@Getter
public class UserPrincipal implements UserDetails {

    private final Long userId;
    private final Long salonId;
    private final String email;
    private final String password;
    private final String fullName;
    private final Set<Role> roles;
    private final Role activeRole;
    private final boolean active;
    private final java.time.LocalDateTime passwordChangedAt;
    private final Collection<? extends GrantedAuthority> authorities;
    /** What this person may do (custom role or built-in defaults). Empty on principals made only to sign a token. */
    private final Set<com.vela.roles.Permission> permissions;

    public UserPrincipal(User user) {
        this(user, Set.of());
    }

    public UserPrincipal(User user, Set<com.vela.roles.Permission> permissions) {
        this(user, permissions, null);
    }

    /**
     * @param viewAs an admin using the app as this role alone, so they see and can do exactly what a person with that
     *               role can (see PermissionResolver.viewAs); null for everyone else
     */
    public UserPrincipal(User user, Set<com.vela.roles.Permission> permissions, Role viewAs) {
        this.userId = user.getUserId();
        this.salonId = user.getSalon() != null ? user.getSalon().getSalonId() : null;
        this.email = user.getEmail();
        this.password = user.getPasswordHash();
        this.fullName = user.getFullName();
        this.roles = viewAs != null ? Set.of(viewAs) : user.getRoles();
        this.activeRole = user.getActiveRole() != null ? user.getActiveRole() :
                (user.getRoles() != null && !user.getRoles().isEmpty() ? user.getRoles().iterator().next() : Role.ROLE_CLIENT);
        this.active = user.isActive();
        this.passwordChangedAt = user.getPasswordChangedAt();
        this.permissions = permissions != null ? Set.copyOf(permissions) : Set.of();
        Set<GrantedAuthority> auth = new java.util.HashSet<>();
        if (this.roles != null) {
            this.roles.forEach(r -> auth.add(new SimpleGrantedAuthority(r.name())));
        } else {
            auth.add(new SimpleGrantedAuthority(Role.ROLE_CLIENT.name()));
        }
        this.permissions.forEach(p -> auth.add(new SimpleGrantedAuthority(p.authority())));
        this.authorities = Set.copyOf(auth);
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return active;
    }
}
