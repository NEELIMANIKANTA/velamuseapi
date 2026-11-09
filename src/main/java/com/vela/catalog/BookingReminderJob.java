package com.vela.catalog;

import com.vela.notify.Notifier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Background messages about visits, all in each salon's own time zone:
 * <ul>
 *   <li>the day before (about 24 hours ahead, only between 8 AM and 9 PM salon time),</li>
 *   <li>about 2 hours before,</li>
 *   <li>"time to rebook" when a service's rebook interval has passed (10 AM to 7 PM salon time;
 *       texted only to people who agreed to offers by text),</li>
 *   <li>closing waitlist spots for days that have passed.</li>
 * </ul>
 * Each message is sent once (the booking records when). Runs on one server instance.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BookingReminderJob {

    private final BookingRepository bookings;
    private final ServiceOfferingRepository services;
    private final WaitlistRepository waitlist;
    private final CatalogService catalog;
    private final Notifier notifier;

    @Value("${vela.reminders.enabled:true}")
    private boolean enabled;

    /** Day-before reminders go out only between these hours, salon time (from inclusive, to exclusive). */
    @Value("${vela.reminders.day-from-hour:8}")
    private int dayFromHour;

    @Value("${vela.reminders.day-to-hour:21}")
    private int dayToHour;

    /** Rebook reminders (marketing) go out only between these hours, salon time. */
    @Value("${vela.rebook.from-hour:10}")
    private int offerFromHour;

    @Value("${vela.rebook.to-hour:19}")
    private int offerToHour;

    @Scheduled(initialDelayString = "${vela.reminders.initial-delay-ms:60000}", fixedDelayString = "${vela.reminders.every-ms:300000}")
    @Transactional
    public void sendVisitReminders() {
        if (!enabled) return;
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        int day = 0, soon = 0;
        for (Booking b : bookings.findByStatusAndBookingDateBetween(Booking.Status.CONFIRMED, today.minusDays(1), today.plusDays(2))) {
            if (b.getClientUserId() == null) continue; // walk-in without an account: nobody to message
            ZoneId zone = catalog.zoneOf(b.getSalonId());
            ZonedDateTime start = ZonedDateTime.of(b.getBookingDate(), b.getStartTime(), zone);
            ZonedDateTime now = ZonedDateTime.now(zone);
            long minutesAhead = Duration.between(now, start).toMinutes();
            if (minutesAhead <= 0) continue;
            boolean justBooked = b.getCreatedAt() != null && b.getCreatedAt().isAfter(LocalDateTime.now().minusHours(1));
            String where = b.getSalonName() != null ? " at " + b.getSalonName() : "";
            String with = b.getStylistName() != null ? " with " + b.getStylistName() : "";
            String when = CatalogService.whenText(b);

            if (b.getReminderDaySentAt() == null && minutesAhead <= 24 * 60 && minutesAhead > 3 * 60) {
                int hour = now.getHour();
                if (justBooked) {
                    b.setReminderDaySentAt(LocalDateTime.now()); // they just booked it; no reminder needed
                } else if (hour >= dayFromHour && hour < dayToHour) {
                    notifier.send(b.getClientUserId(), "REMINDER", "See you tomorrow",
                            b.getServiceName() + with + where + ", " + when + ".", "bookings", Notifier.Text.REMINDER,
                            "Reminder: " + b.getServiceName() + with + where + ", " + when + ". Need to change it? Open the app.");
                    b.setReminderDaySentAt(LocalDateTime.now());
                    day++;
                }
            }
            if (b.getReminderSoonSentAt() == null && minutesAhead <= 2 * 60) {
                if (!justBooked) {
                    notifier.send(b.getClientUserId(), "REMINDER", "Your visit is soon",
                            b.getServiceName() + with + where + " starts at "
                                    + b.getStartTime().format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US)) + ".",
                            "bookings", Notifier.Text.REMINDER,
                            "See you soon: " + b.getServiceName() + where + " at "
                                    + b.getStartTime().format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US)) + ".");
                    soon++;
                }
                b.setReminderSoonSentAt(LocalDateTime.now());
                if (b.getReminderDaySentAt() == null) b.setReminderDaySentAt(LocalDateTime.now());
            }
            bookings.save(b);
        }
        if (day + soon > 0) log.info("Visit reminders sent: {} day-before, {} soon", day, soon);
    }

    @Scheduled(initialDelayString = "${vela.reminders.initial-delay-ms:60000}", fixedDelayString = "${vela.rebook.every-ms:3600000}")
    @Transactional
    public void sendRebookNudges() {
        if (!enabled) return;
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Map<Long, Optional<ServiceOffering>> serviceCache = new HashMap<>();
        int sent = 0;
        // Visits completed between a week and a year ago that haven't had a nudge.
        List<Booking> done = bookings.findByStatusAndRebookNudgeSentAtIsNullAndBookingDateBetween(
                Booking.Status.COMPLETED, today.minusDays(366), today.minusDays(6));
        for (Booking b : done) {
            if (b.getClientUserId() == null) continue;
            Optional<ServiceOffering> s = serviceCache.computeIfAbsent(b.getServiceId(), services::findById);
            Integer weeks = s.map(ServiceOffering::getRebookWeeks).orElse(null);
            if (weeks == null || weeks <= 0 || s.map(x -> !Boolean.TRUE.equals(x.getActive())).orElse(true)) continue;
            ZoneId zone = catalog.zoneOf(b.getSalonId());
            ZonedDateTime now = ZonedDateTime.now(zone);
            LocalDate due = b.getBookingDate().plusWeeks(weeks);
            if (now.toLocalDate().isBefore(due)) continue;
            // Far past due (e.g. the interval was just switched on): mark it and move on quietly.
            if (now.toLocalDate().isAfter(due.plusDays(14))) {
                b.setRebookNudgeSentAt(LocalDateTime.now());
                bookings.save(b);
                continue;
            }
            if (now.getHour() < offerFromHour || now.getHour() >= offerToHour) continue;
            boolean alreadyBooked = bookings.existsByClientUserIdAndServiceIdAndStatusAndBookingDateGreaterThanEqual(
                    b.getClientUserId(), b.getServiceId(), Booking.Status.CONFIRMED, now.toLocalDate());
            if (!alreadyBooked) {
                notifier.send(b.getClientUserId(), "REBOOK", "Time for your next " + b.getServiceName(),
                        "It's been " + weeks + " week" + (weeks == 1 ? "" : "s") + " since your last " + b.getServiceName()
                                + ". Book your next visit when you're ready.", "book", Notifier.Text.OFFER,
                        "It's been " + weeks + " weeks since your last " + b.getServiceName() + ". Book your next visit in the app.");
                sent++;
            }
            b.setRebookNudgeSentAt(LocalDateTime.now());
            bookings.save(b);
        }
        if (sent > 0) log.info("Rebook reminders sent: {}", sent);
    }

    /** Daily: waitlist spots for days that have passed are closed. */
    @Scheduled(cron = "${vela.waitlist.cleanup-cron:0 15 4 * * *}", zone = "UTC")
    @Transactional
    public void closePastWaitlist() {
        // Days before yesterday (UTC): no US time zone is still on them.
        int n = waitlist.closePast(LocalDate.now(ZoneOffset.UTC).minusDays(1));
        if (n > 0) log.info("Closed {} past waitlist spot(s)", n);
    }
}
