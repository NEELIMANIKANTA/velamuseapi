package com.vela.marketing;

import com.vela.catalog.BookingRepository;
import com.vela.catalog.CatalogService;
import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.notify.SmsSender;
import com.vela.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.regex.Pattern;

/** Which clients of a business a message is for, and whether each one can be reached on each channel. */
@Component
@RequiredArgsConstructor
public class Audiences {

    static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final BookingRepository bookings;
    private final UserRepository users;
    private final MarketingOptOutRepository optOuts;
    private final CatalogService catalog;

    /** First and last completed visit of one client. */
    record Span(LocalDate first, LocalDate last) {
    }

    LocalDate today(Long salonId) {
        return ZonedDateTime.now(catalog.zoneOf(salonId)).toLocalDate();
    }

    Map<Long, Span> spans(Long salonId) {
        Map<Long, Span> out = new HashMap<>();
        for (Object[] row : bookings.visitSpanBySalon(salonId)) {
            out.put((Long) row[0], new Span((LocalDate) row[1], (LocalDate) row[2]));
        }
        return out;
    }

    /** People who can get marketing from this business: active, and not its own staff or students. */
    static boolean client(User u, Long salonId) {
        if (u == null || !u.isActive() || u.getDeletedAt() != null) return false;
        Set<Role> r = u.getRoles() == null ? Set.of() : u.getRoles();
        if (r.contains(Role.ROLE_ADMIN)) return false;
        boolean worksHere = u.getSalon() != null && Objects.equals(u.getSalon().getSalonId(), salonId)
                && (r.contains(Role.ROLE_MANAGER) || r.contains(Role.ROLE_STYLIST) || r.contains(Role.ROLE_STUDENT));
        return !worksHere;
    }

    /** The clients a campaign audience picks, sorted by id. */
    List<User> pick(Long salonId, Campaign.Audience audience, Integer weeks, Long serviceId) {
        LocalDate today = today(salonId);
        int w = weeks == null || weeks < 1 ? 8 : Math.min(weeks, 260);
        Set<Long> ids = new LinkedHashSet<>();
        Map<Long, Span> spans;
        switch (audience == null ? Campaign.Audience.ALL_CLIENTS : audience) {
            case ALL_CLIENTS -> ids.addAll(bookings.clientIdsAtSalon(salonId));
            case LAPSED -> {
                spans = spans(salonId);
                Set<Long> upcoming = new HashSet<>(bookings.clientsWithUpcoming(salonId, today));
                spans.forEach((id, s) -> {
                    if (s.last().isBefore(today.minusWeeks(w)) && !upcoming.contains(id)) ids.add(id);
                });
            }
            case RECENT -> spans(salonId).forEach((id, s) -> {
                if (!s.last().isBefore(today.minusWeeks(w))) ids.add(id);
            });
            case NEW_CLIENTS -> spans(salonId).forEach((id, s) -> {
                if (!s.first().isBefore(today.minusWeeks(w))) ids.add(id);
            });
            case SERVICE -> {
                if (serviceId == null) throw new IllegalArgumentException("Choose the service");
                ids.addAll(bookings.clientsWithService(salonId, serviceId, today.minusWeeks(weeks == null ? 52 : w)));
            }
            case BIRTHDAY_MONTH -> {
                String mm = String.format("%02d-", today.getMonthValue());
                for (User u : users.findAllById(bookings.clientIdsAtSalon(salonId))) {
                    if (u.getBirthdayMd() != null && u.getBirthdayMd().startsWith(mm)) ids.add(u.getUserId());
                }
            }
        }
        if (ids.isEmpty()) return List.of();
        List<User> out = new ArrayList<>();
        for (User u : users.findAllById(ids)) if (client(u, salonId)) out.add(u);
        out.sort(Comparator.comparing(User::getUserId));
        return out;
    }

    /** Opted-out channels per client at this business. */
    Map<Long, Set<String>> optOutsAt(Long salonId) {
        Map<Long, Set<String>> m = new HashMap<>();
        for (MarketingOptOut o : optOuts.findBySalonId(salonId)) m.computeIfAbsent(o.getUserId(), k -> new HashSet<>()).add(o.getChannel());
        return m;
    }

    Set<String> optOutsOf(Long userId, Long salonId) {
        Set<String> s = new HashSet<>();
        for (MarketingOptOut o : optOuts.findByUserId(userId)) if (Objects.equals(o.getSalonId(), salonId)) s.add(o.getChannel());
        return s;
    }

    /** Why this client can't get this channel, or null when they can. */
    static String blocked(User u, Channel c, Set<String> optedOut) {
        if (optedOut != null && optedOut.contains(c.name())) return "Unsubscribed from this business";
        switch (c) {
            case IN_APP -> {
                return null;
            }
            case EMAIL -> {
                if (!u.wantsEmailOffers()) return "Turned off offer emails";
                if (u.getEmail() == null || !EMAIL.matcher(u.getEmail()).matches() || u.getEmail().endsWith(".invalid")) return "No email address";
                return null;
            }
            case SMS -> {
                if (!u.wantsSmsOffers()) return "Hasn't agreed to offer texts";
                String n = SmsSender.toE164(u.getCountryCode(), u.getPhone());
                if (n == null) return "No mobile number";
                if (!n.equals(u.getSmsConsentPhone())) return "Number changed since they agreed";
                return null;
            }
            case WHATSAPP -> {
                if (!u.wantsWhatsappOffers()) return "Hasn't agreed to WhatsApp offers";
                String n = SmsSender.toE164(u.getCountryCode(), u.getPhone());
                if (n == null) return "No mobile number";
                if (!n.equals(u.getWhatsappConsentPhone())) return "Number changed since they agreed";
                return null;
            }
        }
        return null;
    }

    static String numberOf(User u) {
        return SmsSender.toE164(u.getCountryCode(), u.getPhone());
    }

    List<Long> bookingsUpcoming(Long salonId, LocalDate from) {
        return bookings.clientsWithUpcoming(salonId, from);
    }

    List<Long> clientIds(Long salonId) {
        return bookings.clientIdsAtSalon(salonId);
    }

    /** Businesses where this person has booked. */
    List<Long> clientSalons(Long userId) {
        return bookings.salonIdsOfClient(userId);
    }
}
