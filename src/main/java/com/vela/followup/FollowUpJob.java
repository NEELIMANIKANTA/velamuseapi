package com.vela.followup;

import com.vela.catalog.Booking;
import com.vela.catalog.BookingRepository;
import com.vela.catalog.CatalogService;
import com.vela.entity.ConsultationRecord;
import com.vela.entity.User;
import com.vela.notify.NotificationRepository;
import com.vela.notify.Notifier;
import com.vela.repository.ConsultationRecordRepository;
import com.vela.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.*;

/**
 * Messages to clients after a signed consultation, each sent once and only between 10 AM and 7 PM salon time:
 * <ul>
 *   <li>2 days later: "How is your hair?" (they rate it 1-5 in the app),</li>
 *   <li>when the upkeep plan's weeks have passed and nothing is booked: "Time for your refresh"
 *       (also texted to people who agreed to offers by text),</li>
 *   <li>weekly, for people who turned tips on: one item from their care plan.</li>
 * </ul>
 * Practice consultations and clients without an account get nothing.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FollowUpJob {

    static final int CHECK_IN_AFTER_DAYS = 2;
    static final int CHECK_IN_UNTIL_DAYS = 7;
    static final int REFRESH_LATE_DAYS = 14;
    static final int LOOK_BACK_DAYS = 180;

    private final ConsultationRecordRepository consultations;
    private final ConsultationFollowUpRepository followUps;
    private final BookingRepository bookings;
    private final UserRepository users;
    private final NotificationRepository notifications;
    private final NextVisitService nextVisit;
    private final CatalogService catalog;
    private final Notifier notifier;

    @Value("${vela.followups.enabled:true}")
    private boolean enabled;

    @Value("${vela.followups.from-hour:10}")
    private int fromHour;

    @Value("${vela.followups.to-hour:19}")
    private int toHour;

    @Scheduled(initialDelayString = "${vela.followups.initial-delay-ms:120000}", fixedDelayString = "${vela.followups.every-ms:1800000}")
    @Transactional
    public void run() {
        if (!enabled) return;
        int sent = 0;
        LocalDateTime now = LocalDateTime.now();
        Map<String, Optional<User>> clients = new HashMap<>();
        Map<String, String> latest = new HashMap<>();
        Set<Long> tipped = new HashSet<>();
        for (ConsultationRecord r : consultations.findBySignedAtAfter(now.minusDays(LOOK_BACK_DAYS))) {
            String email = r.getClientEmail();
            if (email == null || email.isBlank()) continue;
            Map<String, Object> payload = nextVisit.payload(r);
            if (NextVisitService.practice(payload)) continue;
            User client = clients.computeIfAbsent(email.toLowerCase(Locale.ROOT),
                    e -> users.findByEmail(e)).orElse(null);
            if (client == null) continue;
            ZoneId zone = catalog.zoneOf(r.getSalonId());
            int hour = ZonedDateTime.now(zone).getHour();
            if (hour < fromHour || hour >= toHour) continue;
            try {
                sent += checkIn(r, payload, client, now);
                boolean isLatest = r.getId().equals(latest.computeIfAbsent(email.toLowerCase(Locale.ROOT), e -> {
                    ConsultationRecord l = nextVisit.latestSigned(e);
                    return l == null ? "" : l.getId();
                }));
                if (isLatest) {
                    sent += refresh(r, payload, client, zone);
                    if (tipped.add(client.getUserId())) sent += tip(r, payload, client, now);
                }
            } catch (RuntimeException e) {
                log.warn("Follow-up for consultation {} failed: {}", r.getId(), e.getMessage());
            }
        }
        if (sent > 0) log.info("Sent {} consultation follow-ups", sent);
    }

    int checkIn(ConsultationRecord r, Map<String, Object> payload, User client, LocalDateTime now) {
        LocalDateTime signed = r.getSignedAt();
        if (signed.isAfter(now.minusDays(CHECK_IN_AFTER_DAYS)) || signed.isBefore(now.minusDays(CHECK_IN_UNTIL_DAYS))) return 0;
        if (followUps.existsByConsultationIdAndKind(r.getId(), ConsultationFollowUp.Kind.CHECK_IN)) return 0;
        String service = Objects.toString(payload.get("service"), "your visit");
        notifier.inbox(client.getUserId(), "CHECKIN", "How is your hair?",
                "Tell us how your " + service + " feels a couple of days on. Tap to rate it from 1 to 5.", "checkin");
        save(r, client, ConsultationFollowUp.Kind.CHECK_IN, null);
        return 1;
    }

    int refresh(ConsultationRecord r, Map<String, Object> payload, User client, ZoneId zone) {
        Integer weeks = NextVisitService.weeksOf(payload);
        if (weeks == null) return 0;
        LocalDate today = LocalDate.now(zone);
        LocalDate due = nextVisit.visitDay(r).plusWeeks(weeks);
        if (today.isBefore(due) || today.isAfter(due.plusDays(REFRESH_LATE_DAYS))) return 0;
        if (followUps.existsByConsultationIdAndKind(r.getId(), ConsultationFollowUp.Kind.REFRESH_DUE)) return 0;
        Long id = client.getUserId();
        // Already booked, or the booking reminders just sent a "time to rebook": nothing to add.
        if (bookings.existsByClientUserIdAndStatusAndBookingDateGreaterThanEqual(id, Booking.Status.CONFIRMED, today)
                || notifications.existsByUserIdAndKindAndCreatedAtAfter(id, "REBOOK", LocalDateTime.now().minusDays(REFRESH_LATE_DAYS))) {
            save(r, client, ConsultationFollowUp.Kind.REFRESH_DUE, null); // settled: never send it late
            return 0;
        }
        String service = Objects.toString(payload.get("service"), "hair");
        String stylist = payload.get("stylistName") == null ? "" : " with " + payload.get("stylistName");
        String body = "Your " + service + " is due for a refresh. Book your next visit" + stylist + " in the app.";
        notifier.send(id, "REFRESH", "Time for your refresh", body, "journey", Notifier.Text.OFFER,
                "Your " + service + " is due for a refresh. Book your next visit in the Vela Muse app.");
        save(r, client, ConsultationFollowUp.Kind.REFRESH_DUE, null);
        return 1;
    }

    @SuppressWarnings("unchecked")
    int tip(ConsultationRecord r, Map<String, Object> payload, User client, LocalDateTime now) {
        if (!client.wantsWeeklyTips()) return 0;
        List<String> items = new ArrayList<>();
        for (String key : List.of("treatmentSuggestions", "foodAndDietSuggestions")) {
            if (payload.get(key) instanceof List<?> l) {
                for (Object o : l) if (o != null && !String.valueOf(o).isBlank()) items.add(String.valueOf(o).trim());
            }
        }
        if (items.isEmpty()) return 0;
        Optional<ConsultationFollowUp> last = followUps.findFirstByClientUserIdAndKindOrderBySentAtDesc(client.getUserId(), ConsultationFollowUp.Kind.TIP);
        if (last.isPresent() && last.get().getSentAt().isAfter(now.minusDays(7))) return 0;
        if (last.isEmpty() && r.getSignedAt().isAfter(now.minusDays(3))) return 0; // let the check-in go first
        int next = followUps.findByConsultationIdAndKindOrderBySentAtDesc(r.getId(), ConsultationFollowUp.Kind.TIP).stream()
                .findFirst().map(f -> f.getTipIndex() == null ? 0 : f.getTipIndex() + 1).orElse(0) % items.size();
        String tip = items.get(next);
        notifier.inbox(client.getUserId(), "TIP", "Your weekly hair tip", tip.length() > 480 ? tip.substring(0, 477) + "..." : tip, "journey");
        save(r, client, ConsultationFollowUp.Kind.TIP, next);
        return 1;
    }

    private void save(ConsultationRecord r, User client, ConsultationFollowUp.Kind kind, Integer tipIndex) {
        followUps.save(ConsultationFollowUp.builder().consultationId(r.getId()).clientUserId(client.getUserId())
                .kind(kind).sentAt(LocalDateTime.now()).tipIndex(tipIndex).build());
    }
}
