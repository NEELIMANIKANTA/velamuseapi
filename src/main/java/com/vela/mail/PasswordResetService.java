package com.vela.mail;

import com.vela.billing.BillingService;
import com.vela.entity.AuditCategory;
import com.vela.entity.AuditOperationType;
import com.vela.entity.User;
import com.vela.repository.UserRepository;
import com.vela.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * "Forgot password": emails a one-time link (valid {@value #MINUTES} minutes). The answer is the same whether or not
 * an account uses the email, requests are rate-limited, and a reset signs the person out everywhere else.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    static final int MINUTES = 30;
    static final int PER_EMAIL_PER_HOUR = 3;
    static final int PER_IP_PER_HOUR = 20;

    private final PasswordResetTokenRepository tokens;
    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final EmailService email;
    private final BillingService billing;
    private final AuditLogService audit;

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Deque<Long>> recent = new ConcurrentHashMap<>();

    /** Always the same answer for any email (so nobody can find out who has an account). */
    @Transactional
    public Map<String, Object> request(String emailInput, String ip) {
        if (!email.anyReady()) {
            return Map.of("available", false,
                    "message", "Password reset by email isn't set up yet. Salon staff and students: ask your salon manager. Clients: contact the studio.");
        }
        String addr = emailInput == null ? "" : emailInput.trim().toLowerCase(Locale.ROOT);
        Map<String, Object> answer = Map.of("available", true,
                "message", "If an account uses " + (addr.isEmpty() ? "that email" : addr) + ", we've sent a link to reset the password. It works for " + MINUTES + " minutes.");
        if (addr.isEmpty() || !addr.contains("@") || addr.length() > 200) return answer;
        if (limited("ip:" + ip, PER_IP_PER_HOUR) || limited("email:" + addr, PER_EMAIL_PER_HOUR)) {
            log.info("Password reset request rate-limited");
            return answer;
        }
        User u = users.findByEmail(addr).or(() -> users.findByEmail(emailInput.trim())).orElse(null);
        if (u == null || !u.isActive() || "DELETED".equals(u.getAuthProvider())) return answer;

        // A new link replaces any earlier one.
        for (PasswordResetToken old : tokens.findByUserIdAndUsedAtIsNull(u.getUserId())) {
            old.setUsedAt(LocalDateTime.now());
            tokens.save(old);
        }
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        tokens.save(PasswordResetToken.builder().userId(u.getUserId()).tokenHash(sha256(token))
                .expiresAt(LocalDateTime.now().plusMinutes(MINUTES)).requestIp(ip).build());
        String link = billing.webAddress() + "/reset-password?token=" + token;
        // Sent from the person's studio email account when it has one, otherwise the Vela Muse default.
        email.send(EmailService.PASSWORD_RESET, u.getEmail(), Map.of(
                "name", firstName(u), "email", u.getEmail(), "resetLink", link, "minutes", String.valueOf(MINUTES)), salonOf(u));
        audit(u, "PASSWORD_RESET_REQUESTED", "Asked for a password reset link", ip);
        return answer;
    }

    /** Days a welcome (set your password) link works. */
    public static final int WELCOME_DAYS = 7;

    /**
     * A link for a new account to choose its password (the reset page, opened as a welcome). Ends any earlier link.
     * The school adding the person sends it by email or shares it; it works once, for {@link #WELCOME_DAYS} days.
     */
    @Transactional
    public String welcomeLink(User u) {
        for (PasswordResetToken old : tokens.findByUserIdAndUsedAtIsNull(u.getUserId())) {
            old.setUsedAt(LocalDateTime.now());
            tokens.save(old);
        }
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        tokens.save(PasswordResetToken.builder().userId(u.getUserId()).tokenHash(sha256(token))
                .expiresAt(LocalDateTime.now().plusDays(WELCOME_DAYS)).build());
        return billing.webAddress() + "/reset-password?welcome=1&token=" + token;
    }

    /** Whether a link still works (for the reset page). */
    @Transactional(readOnly = true)
    public Map<String, Object> check(String token) {
        PasswordResetToken t = find(token);
        if (t == null) return Map.of("valid", false, "message", "This link has expired or was already used. Ask for a new one.");
        String addr = users.findById(t.getUserId()).map(User::getEmail).orElse("");
        return Map.of("valid", true, "email", EmailService.mask(addr));
    }

    @Transactional
    public Map<String, Object> reset(String token, String password, String ip) {
        PasswordResetToken t = find(token);
        if (t == null) throw new IllegalArgumentException("This link has expired or was already used. Ask for a new one.");
        if (password == null || password.length() < 6 || password.length() > 100) {
            throw new IllegalArgumentException("Password must be at least 6 characters");
        }
        User u = users.findById(t.getUserId()).orElseThrow(() -> new IllegalArgumentException("Account not found"));
        if (!u.isActive() || "DELETED".equals(u.getAuthProvider())) throw new IllegalArgumentException("This account can't be used.");
        u.setPasswordHash(encoder.encode(password));
        u.setPasswordChangedAt(LocalDateTime.now());
        users.save(u);
        t.setUsedAt(LocalDateTime.now());
        tokens.save(t);
        for (PasswordResetToken other : tokens.findByUserIdAndUsedAtIsNull(u.getUserId())) {
            other.setUsedAt(LocalDateTime.now());
            tokens.save(other);
        }
        email.send(EmailService.PASSWORD_CHANGED, u.getEmail(), Map.of("name", firstName(u), "email", u.getEmail()), salonOf(u));
        audit(u, "PASSWORD_RESET", "Password changed with a reset link; other sign-ins ended", ip);
        return Map.of("reset", true, "message", "Your password was changed. Sign in with your new password.");
    }

    // ------------------------------------------------------------------ helpers

    PasswordResetToken find(String token) {
        if (token == null || token.length() < 20 || token.length() > 100) return null;
        return tokens.findByTokenHash(sha256(token))
                .filter(t -> t.getUsedAt() == null && t.getExpiresAt().isAfter(LocalDateTime.now()))
                .orElse(null);
    }

    boolean limited(String key, int perHour) {
        long now = System.currentTimeMillis();
        Deque<Long> q = recent.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && now - q.peekFirst() > 3_600_000L) q.pollFirst();
            if (q.size() >= perHour) return true;
            q.addLast(now);
            return false;
        }
    }

    static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static Long salonOf(User u) {
        return u.getSalon() == null ? null : u.getSalon().getSalonId();
    }

    static String firstName(User u) {
        String n = u.getFullName() == null ? "" : u.getFullName().trim();
        return n.isEmpty() ? "there" : n.split("\\s+")[0];
    }

    void audit(User u, String action, String description, String ip) {
        try {
            audit.log(AuditOperationType.UPDATE, AuditCategory.AUTHENTICATION, action, description,
                    u.getUserId(), u.getEmail(), u.getFullName(), u.getActiveRole() == null ? null : u.getActiveRole().name(),
                    "User", String.valueOf(u.getUserId()), u.getFullName(), ip, null, true);
        } catch (RuntimeException e) {
            log.debug("Audit log failed: {}", e.getMessage());
        }
    }
}
