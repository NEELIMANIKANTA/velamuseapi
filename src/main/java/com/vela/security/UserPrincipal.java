package com.vela.security;

import com.vela.entity.Role;
import com.vela.entity.User;
import lombok.Getter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;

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

    public UserPrincipal(User user) {
        this.userId = user.getUserId();
        this.salonId = user.getSalon() != null ? user.getSalon().getSalonId() : null;
        this.email = user.getEmail();
        this.password = user.getPasswordHash();
        this.fullName = user.getFullName();
        this.roles = user.getRoles();
        this.activeRole = user.getActiveRole() != null ? user.getActiveRole() :
                (user.getRoles() != null && !user.getRoles().isEmpty() ? user.getRoles().iterator().next() : Role.ROLE_CLIENT);
        this.active = user.isActive();
        this.passwordChangedAt = user.getPasswordChangedAt();
        this.authorities = user.getRoles() != null
                ? user.getRoles().stream()
                .map(r -> new SimpleGrantedAuthority(r.name()))
                .collect(Collectors.toSet())
                : Set.of(new SimpleGrantedAuthority(Role.ROLE_CLIENT.name()));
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
