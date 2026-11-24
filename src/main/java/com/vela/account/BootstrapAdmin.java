package com.vela.account;

import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Locale;

/**
 * One-time setup for when nobody can sign in as an admin: the server owner puts an email and a password in the
 * server's settings (VELA_BOOTSTRAP_ADMIN_EMAIL / VELA_BOOTSTRAP_ADMIN_PASSWORD), restarts, and that account exists
 * with every role (or gets every role and the new password if it already exists). Then the two settings are removed.
 * The password is never logged.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BootstrapAdmin {

    private final UserRepository users;
    private final SalonRepository salons;
    private final PasswordEncoder encoder;

    @Value("${vela.bootstrap.admin-email:}")
    private String email;

    @Value("${vela.bootstrap.admin-password:}")
    private String password;

    @Value("${vela.bootstrap.admin-name:Admin}")
    private String name;

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void run() {
        if (email == null || email.isBlank() || password == null || password.isBlank()) return;
        String clean = email.trim().toLowerCase(Locale.ROOT);
        if (!clean.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            log.warn("Bootstrap admin skipped: '{}' is not an email address", clean);
            return;
        }
        if (password.length() < 8) {
            log.warn("Bootstrap admin skipped: the password must be at least 8 characters");
            return;
        }
        EnumSet<Role> all = EnumSet.of(Role.ROLE_ADMIN, Role.ROLE_MANAGER, Role.ROLE_STYLIST, Role.ROLE_STUDENT, Role.ROLE_CLIENT);
        // Stylist, student and manager belong to a studio: the first one.
        Salon studio = salons.findAll().stream().min(Comparator.comparing(Salon::getSalonId)).orElse(null);
        User u = users.findByEmail(clean).orElse(null);
        boolean created = u == null;
        if (created) {
            u = User.builder()
                    .fullName(name == null || name.isBlank() ? "Admin" : name.trim())
                    .email(clean)
                    .countryCode("+1")
                    .authProvider("LOCAL")
                    .active(true)
                    .verified(true)
                    .createdAt(LocalDateTime.now())
                    .build();
        }
        java.util.Set<Role> roles = new java.util.HashSet<>(u.getRoles() == null ? java.util.Set.of() : u.getRoles());
        roles.addAll(all);
        u.setRoles(roles);
        u.setActiveRole(Role.ROLE_ADMIN);
        if (u.getSalon() == null) u.setSalon(studio);
        u.setActive(true);
        u.setPasswordHash(encoder.encode(password));
        u.setPasswordChangedAt(LocalDateTime.now());
        users.save(u);
        log.warn("Bootstrap admin {} for {} with all roles. Remove VELA_BOOTSTRAP_ADMIN_EMAIL and VELA_BOOTSTRAP_ADMIN_PASSWORD "
                + "from the server settings now.", created ? "created" : "updated", clean);
    }
}
