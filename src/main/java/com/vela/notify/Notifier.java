package com.vela.notify;

import com.vela.entity.User;
import com.vela.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Delivers a message to a person: always to their in-app inbox, and by text when they agreed to
 * that kind of text (reminders, or offers) for the number on their profile.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Notifier {

    public enum Text { NONE, REMINDER, OFFER }

    /** Every text names the sender and says how to stop (US carrier and TCPA practice). */
    static final String TEXT_PREFIX = "VELA MUSE: ";
    static final String TEXT_SUFFIX = " Reply STOP to opt out.";

    private final NotificationRepository inbox;
    private final UserRepository users;
    private final SmsSender sms;
    private final PushSender push;
    private final PushTokenRepository pushTokens;
    private final com.vela.school.SchoolMembershipRepository memberships;
    private final com.vela.repository.SalonRepository salons;

    /** Inbox only. Never fails the caller's work: a broken notification is logged and skipped. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void inbox(Long userId, String kind, String title, String body, String link) {
        inbox(userId, kind, title, body, link, null, null);
    }

    /** Inbox only, about a given school (e.g. an invite to a school the person isn't part of yet). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void inboxAt(Long salonId, Long userId, String kind, String title, String body, String link) {
        if (userId == null) return;
        try {
            inbox.save(Notification.builder().userId(userId).kind(kind).salonId(salonId != null ? salonId : schoolFor(userId))
                    .title(cut(title, 120)).body(cut(body, 500)).link(link).build());
            pushToPhones(userId, kind, title, body, link, null);
        } catch (RuntimeException e) {
            log.warn("Could not store a {} notification: {}", kind, e.getClass().getSimpleName());
        }
    }

    /**
     * Inbox with a picture: {@code imageUrl} is stored ("/catalog/images/{id}"), {@code pushImageUrl}
     * is the full link Firebase downloads for the phone notification.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void inbox(Long userId, String kind, String title, String body, String link, String imageUrl, String pushImageUrl) {
        if (userId == null) return;
        try {
            inbox.save(Notification.builder().userId(userId).kind(kind).salonId(schoolFor(userId))
                    .title(cut(title, 120)).body(cut(body, 500)).link(link).imageUrl(imageUrl).build());
            pushToPhones(userId, kind, title, body, link, pushImageUrl);
        } catch (RuntimeException e) {
            log.warn("Could not store a {} notification: {}", kind, e.getClass().getSimpleName());
        }
    }

    /**
     * The school a notification is about: the school the person acting is working in, when the recipient belongs to it
     * too; otherwise the recipient's current school.
     */
    private Long schoolFor(Long recipientId) {
        Long actorSchool = null;
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof com.vela.security.UserPrincipal p) actorSchool = p.getSalonId();
        User r = users.findById(recipientId).orElse(null);
        Long theirs = r == null || r.getSalon() == null ? null : r.getSalon().getSalonId();
        if (actorSchool == null || actorSchool.equals(theirs)) return theirs != null ? theirs : actorSchool;
        boolean member = memberships.findByUserIdAndSalonId(recipientId, actorSchool)
                .filter(m -> m.getStatus() != com.vela.school.SchoolMembership.Status.DECLINED).isPresent();
        return member ? actorSchool : theirs;
    }

    /** Inbox, plus a text when the person agreed to this kind of text. Returns true when a text was queued. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean send(Long userId, String kind, String title, String body, String link, Text text, String smsBody) {
        inbox(userId, kind, title, body, link);
        if (text == Text.NONE || userId == null) return false;
        User u = users.findById(userId).orElse(null);
        String to = textableNumber(u, text);
        if (to == null) return false;
        return sms.send(to, TEXT_PREFIX + (smsBody != null ? smsBody : body) + TEXT_SUFFIX);
    }

    /** The same message as a phone notification on every phone the person is signed in on. */
    private void pushToPhones(Long userId, String kind, String title, String body, String link, String imageUrl) {
        if (!push.enabled()) return;
        List<String> tokens = pushTokens.findByUserId(userId).stream().map(PushToken::getToken).toList();
        if (tokens.isEmpty()) return;
        int badge = (int) Math.min(99, inbox.countByUserIdAndReadAtIsNull(userId));
        push.send(tokens, cut(title, 120), cut(body, 240), imageUrl, Map.of("kind", kind, "link", link == null ? "" : link), badge,
                bad -> {
                    try {
                        pushTokens.deleteById(bad);
                    } catch (RuntimeException ignored) {
                    }
                });
    }

    // ------------------------------------------------------------------ phones (push tokens)

    @Transactional
    public void registerPhone(Long userId, String token, String platform) {
        if (token == null || token.isBlank() || token.length() > 255) throw new IllegalArgumentException("Invalid notification token");
        String p = "IOS".equalsIgnoreCase(platform) ? "IOS" : "ANDROID";
        PushToken t = pushTokens.findById(token.trim()).orElseGet(() -> PushToken.builder().token(token.trim()).build());
        t.setUserId(userId); // a phone signed in to another account now belongs to this one
        t.setPlatform(p);
        pushTokens.save(t);
    }

    @Transactional
    public void unregisterPhone(Long userId, String token) {
        if (token == null) return;
        pushTokens.findById(token.trim()).filter(t -> Objects.equals(t.getUserId(), userId)).ifPresent(pushTokens::delete);
    }

    /** The number to text, or null when this person hasn't agreed to this kind of text for their current number. */
    static String textableNumber(User u, Text text) {
        if (u == null || !u.isActive() || u.getDeletedAt() != null) return null;
        boolean agreed = text == Text.REMINDER ? u.wantsSmsReminders() : text == Text.OFFER && u.wantsSmsOffers();
        if (!agreed) return null;
        String number = SmsSender.toE164(u.getCountryCode(), u.getPhone());
        // Consent was given for a specific number; a changed number needs a fresh opt-in.
        if (number == null || !number.equals(u.getSmsConsentPhone())) return null;
        return number;
    }

    // ------------------------------------------------------------------ inbox API

    @Transactional(readOnly = true)
    public Map<String, Object> list(Long userId) {
        List<Notification> list = inbox.findTop50ByUserIdOrderByCreatedAtDesc(userId);
        Map<Long, String> names = new HashMap<>();
        Set<Long> ids = new HashSet<>();
        for (Notification n : list) if (n.getSalonId() != null) ids.add(n.getSalonId());
        if (!ids.isEmpty()) salons.findAllById(ids).forEach(s -> names.put(s.getSalonId(), s.getName()));
        List<Map<String, Object>> items = list.stream().map(n -> {
            Map<String, Object> m = json(n);
            m.put("salonId", n.getSalonId());
            m.put("salonName", n.getSalonId() == null ? null : names.get(n.getSalonId()));
            return m;
        }).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items);
        out.put("unread", inbox.countByUserIdAndReadAtIsNull(userId));
        return out;
    }

    @Transactional(readOnly = true)
    public long unread(Long userId) {
        return inbox.countByUserIdAndReadAtIsNull(userId);
    }

    @Transactional
    public void markRead(Long userId, Long id) {
        Notification n = inbox.findById(id).orElseThrow(() -> new IllegalArgumentException("Notification not found"));
        if (!Objects.equals(n.getUserId(), userId)) throw new IllegalArgumentException("Notification not found");
        if (n.getReadAt() == null) {
            n.setReadAt(LocalDateTime.now());
            inbox.save(n);
        }
    }

    @Transactional
    public void markAllRead(Long userId) {
        inbox.markAllRead(userId, LocalDateTime.now());
    }

    static Map<String, Object> json(Notification n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", n.getId());
        m.put("kind", n.getKind());
        m.put("title", n.getTitle());
        m.put("body", n.getBody());
        m.put("link", n.getLink());
        m.put("imageUrl", n.getImageUrl());
        m.put("read", n.getReadAt() != null);
        m.put("createdAt", n.getCreatedAt());
        return m;
    }

    private static String cut(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }
}
