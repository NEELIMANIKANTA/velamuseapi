package com.vela.notify;

import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.*;
import java.util.regex.Pattern;

/**
 * A message the admin writes (offer, news, closing day) to everyone, all clients or all staff,
 * optionally of one salon. It goes to each person's inbox and, as a phone notification, to their phones.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminMessageService {

    public enum Audience { EVERYONE, CLIENTS, STAFF }

    /** Only photos uploaded to this server (POST /catalog/images). */
    private static final Pattern IMAGE = Pattern.compile("^/catalog/images/[0-9a-fA-F-]{36}$");
    private static final Set<Role> STAFF = EnumSet.of(Role.ROLE_STYLIST, Role.ROLE_STUDENT, Role.ROLE_MANAGER, Role.ROLE_ADMIN);

    private final UserRepository users;
    private final Notifier notifier;
    private final PushTokenRepository pushTokens;

    @Value("${vela.server.public-url:${VELA_PUBLIC_URL:}}")
    private String publicUrl;

    public record Request(String title, String body, String imageUrl, String audience, Long salonId) {}

    public Map<String, Object> send(Request r, Long senderId) {
        String title = r.title() == null ? "" : r.title().trim();
        String body = r.body() == null ? "" : r.body().trim();
        if (title.isEmpty()) throw new IllegalArgumentException("Write a title");
        if (title.length() > 120) throw new IllegalArgumentException("The title can be at most 120 characters");
        if (body.length() > 500) throw new IllegalArgumentException("The message can be at most 500 characters");
        String image = r.imageUrl() == null || r.imageUrl().isBlank() ? null : r.imageUrl().trim();
        if (image != null && !IMAGE.matcher(image).matches()) throw new IllegalArgumentException("Upload the picture again");
        Audience audience;
        try {
            audience = Audience.valueOf(r.audience() == null ? "EVERYONE" : r.audience().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Choose who gets the message");
        }

        List<Long> to = recipients(audience, r.salonId());
        String pushImage = image == null ? null : absolute("/api/v1" + image);
        for (Long id : to) notifier.inbox(id, "MESSAGE", title, body, "", image, pushImage);
        long phones = to.isEmpty() ? 0 : pushTokens.countByUserIdIn(to);
        log.info("Admin message sent by user {} to {} people ({} phones), audience {}", senderId, to.size(), phones, audience);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("people", to.size());
        out.put("phones", phones);
        return out;
    }

    /** How many people a message would reach (shown before sending). */
    public Map<String, Object> count(String audience, Long salonId) {
        Audience a;
        try {
            a = Audience.valueOf(audience == null ? "EVERYONE" : audience.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            a = Audience.EVERYONE;
        }
        List<Long> to = recipients(a, salonId);
        return Map.of("people", to.size(), "phones", to.isEmpty() ? 0L : pushTokens.countByUserIdIn(to));
    }

    List<Long> recipients(Audience audience, Long salonId) {
        List<Long> out = new ArrayList<>();
        for (User u : users.findAll()) {
            if (!u.isActive() || u.getDeletedAt() != null) continue;
            if (salonId != null && (u.getSalon() == null || !salonId.equals(u.getSalon().getSalonId()))) continue;
            Set<Role> roles = u.getRoles() == null ? Set.of() : u.getRoles();
            boolean staff = roles.stream().anyMatch(STAFF::contains);
            boolean client = roles.contains(Role.ROLE_CLIENT);
            boolean match = switch (audience) {
                case EVERYONE -> true;
                case CLIENTS -> client;
                case STAFF -> staff;
            };
            if (match) out.add(u.getUserId());
        }
        return out;
    }

    /** Full link for Firebase to download the picture: the public server address, else this request's address. */
    private String absolute(String path) {
        String base = publicUrl == null ? "" : publicUrl.trim();
        if (base.isEmpty()) base = ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
        return base.replaceAll("/+$", "") + path;
    }
}
