package com.vela.devicelock;

import com.vela.entity.AuditCategory;
import com.vela.entity.AuditOperationType;
import com.vela.entity.User;
import com.vela.entity.UserDevice;
import com.vela.model.response.AuthResponse;
import com.vela.model.response.UserResponse;
import com.vela.repository.UserDeviceRepository;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
import com.vela.security.JwtTokenProvider;
import com.vela.security.UserPrincipal;
import com.vela.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

/**
 * App lock sign-in: after the person unlocks the app with their phone's fingerprint, face or passcode, the phone
 * swaps its device key for a fresh sign-in (and a new key). The key stops working when the person signs out or
 * turns app lock off, changes their password, has the device deactivated, deletes their account, or doesn't use it
 * for {@link #IDLE_DAYS} days.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceUnlockService {

    static final int IDLE_DAYS = 30;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DeviceUnlockKeyRepository keys;
    private final UserRepository users;
    private final UserDeviceRepository devices;
    private final JwtTokenProvider tokens;
    private final AccessRules access;
    private final AuditLogService audit;

    /** The current person turns app lock on for this device: returns the key, shown only this once. */
    @Transactional
    public Map<String, Object> enable(String deviceUniqueId, String ip) {
        UserPrincipal p = access.current();
        String device = cleanDevice(deviceUniqueId);
        User user = users.findById(p.getUserId()).orElseThrow(() -> new IllegalArgumentException("Account not found"));
        if (!deviceActive(user, device)) {
            throw new IllegalArgumentException("Sign in again on this phone before turning on app lock.");
        }
        keys.deleteAll(keys.findByUserIdAndDeviceUniqueId(user.getUserId(), device));
        String key = newKey();
        LocalDateTime now = LocalDateTime.now();
        keys.save(DeviceUnlockKey.builder().userId(user.getUserId()).deviceUniqueId(device).keyHash(hash(key))
                .createdAt(now).lastUsedAt(now).build());
        audit(user, "APP_LOCK_ON", "Turned on app lock (fingerprint, face or phone passcode) on device " + device, ip);
        return Map.of("deviceKey", key);
    }

    /** The current person turns app lock off (or signs out) on this device. */
    @Transactional
    public Map<String, Object> disable(String deviceUniqueId, String ip) {
        UserPrincipal p = access.current();
        String device = cleanDevice(deviceUniqueId);
        var mine = keys.findByUserIdAndDeviceUniqueId(p.getUserId(), device);
        keys.deleteAll(mine);
        if (!mine.isEmpty()) users.findById(p.getUserId()).ifPresent(u -> audit(u, "APP_LOCK_OFF", "Turned off app lock on device " + device, ip));
        return Map.of("removed", !mine.isEmpty());
    }

    /**
     * The phone was unlocked: a fresh sign-in and a new key, or an error that sends the person to the sign-in screen.
     * A refused key is deleted, so the refusal must not roll that back.
     */
    @Transactional(noRollbackFor = UnlockRefused.class)
    public AuthResponse unlock(String deviceKey, String deviceUniqueId, String ip) {
        String device = cleanDevice(deviceUniqueId);
        if (deviceKey == null || deviceKey.isBlank()) throw new UnlockRefused();
        DeviceUnlockKey k = keys.findByKeyHash(hash(deviceKey.trim())).orElseThrow(UnlockRefused::new);
        User user = users.findById(k.getUserId()).orElse(null);
        LocalDateTime now = LocalDateTime.now();
        boolean ok = user != null
                && k.getDeviceUniqueId().equals(device)
                && k.getLastUsedAt().isAfter(now.minusDays(IDLE_DAYS))
                && (user.getPasswordChangedAt() == null || user.getPasswordChangedAt().isBefore(k.getCreatedAt()))
                && deviceActive(user, device);
        if (!ok) {
            keys.delete(k);
            throw new UnlockRefused();
        }
        String next = newKey();
        k.setKeyHash(hash(next));
        k.setLastUsedAt(now);
        keys.save(k);
        devices.findByUserAndDeviceUniqueId(user, device).ifPresent(d -> {
            d.setLastLoginAt(now);
            devices.save(d);
        });
        audit(user, "APP_LOCK_SIGN_IN", "Signed in with app lock (fingerprint, face or phone passcode) on device " + device, ip);
        return AuthResponse.builder()
                .token(tokens.generateToken(new UserPrincipal(user)))
                .tokenType("Bearer")
                .expiresInMs(tokens.getExpirationMs())
                .user(UserResponse.fromEntity(user))
                .deviceKey(next)
                .build();
    }

    /** Everything for a person (account deletion). */
    @Transactional
    public void deleteAllFor(Long userId) {
        keys.deleteAll(keys.findByUserId(userId));
    }

    /** Signals "use your password" without saying why (expired, revoked or unknown key). */
    public static class UnlockRefused extends RuntimeException {
        public UnlockRefused() {
            super("App lock sign-in has ended on this phone. Please sign in with your password.");
        }
    }

    boolean deviceActive(User user, String device) {
        return devices.findByUserAndDeviceUniqueId(user, device).map(UserDevice::getActive).map(Boolean.TRUE::equals).orElse(false);
    }

    static String cleanDevice(String deviceUniqueId) {
        String d = deviceUniqueId == null ? "" : deviceUniqueId.trim();
        if (d.isEmpty() || d.length() > 100) throw new IllegalArgumentException("Missing device");
        return d;
    }

    static String newKey() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    static String hash(String key) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void audit(User u, String action, String description, String ip) {
        try {
            audit.log(AuditOperationType.UPDATE, AuditCategory.AUTHENTICATION, action, description,
                    u.getUserId(), u.getEmail(), u.getFullName(), u.getActiveRole() == null ? null : u.getActiveRole().name(),
                    "User", String.valueOf(u.getUserId()), u.getFullName(), ip, null, true);
        } catch (RuntimeException e) {
            log.debug("Audit log failed: {}", e.getMessage());
        }
    }
}
