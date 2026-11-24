package com.vela.billing;

import com.vela.billing.SubscriptionPlan.Audience;
import com.vela.catalog.Booking;
import com.vela.catalog.BookingRepository;
import com.vela.entity.ConsultationRecord;
import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.entity.UserDevice;
import com.vela.repository.ConsultationRecordRepository;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserDeviceRepository;
import com.vela.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The admin's business dashboard: subscription revenue (B2B schools, B2C stylists and client memberships),
 * studio booking payments, and growth and usage, for a date range and optionally one studio.
 */
@Service
@RequiredArgsConstructor
public class BusinessDashboardService {

    private final SubscriptionRepository subs;
    private final SubscriptionPlanRepository plans;
    private final BookingRepository bookings;
    private final UserRepository users;
    private final UserDeviceRepository devices;
    private final ConsultationRecordRepository consultations;
    private final SalonRepository salons;
    private final BillingService billing;

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** B2B = schools and salons paying for their people; B2C = stylists and clients paying for themselves. */
    static String segment(Subscription s) {
        if (s.getAudience() == Audience.SCHOOL) return "B2B";
        if (s.getAudience() == Audience.CLIENT && s.getAccountSalonId() != null) return "STUDIO_MEMBERSHIP";
        return "B2C";
    }

    @Transactional(readOnly = true)
    public Map<String, Object> dashboard(LocalDate from, LocalDate to, Long salonId) {
        if (to == null) to = LocalDate.now();
        if (from == null) from = to.minusDays(29);
        if (from.isAfter(to)) throw new IllegalArgumentException("The start date is after the end date.");
        if (from.plusDays(366).isBefore(to)) throw new IllegalArgumentException("Pick a range of up to one year.");
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();
        Map<Long, String> salonNames = salons.findAll().stream()
                .collect(Collectors.toMap(Salon::getSalonId, s -> Objects.requireNonNullElse(s.getName(), "Studio"), (a, b) -> a));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("from", from.toString());
        out.put("to", to.toString());
        out.put("salonId", salonId);
        out.put("salonName", salonId == null ? null : salonNames.get(salonId));
        out.put("currency", billing.settingsView().get("currency"));
        out.put("subscriptions", subscriptions(from, to, start, end, salonId, salonNames));
        out.put("studioPayments", studioPayments(from, to, start, end, salonId, salonNames));
        out.put("growth", growth(from, to, start, end, salonId, salonNames));
        return out;
    }

    // ------------------------------------------------------------------ subscriptions

    private Map<String, Object> subscriptions(LocalDate from, LocalDate to, LocalDateTime start, LocalDateTime end,
                                              Long salonId, Map<Long, String> salonNames) {
        int grace = billing.settingsGrace();
        Map<Long, SubscriptionPlan> planById = plans.findAll().stream()
                .collect(Collectors.toMap(SubscriptionPlan::getId, Function.identity()));
        List<Subscription> all = subs.findAll().stream()
                .filter(s -> salonId == null || salonId.equals(s.getSalonId()) || salonId.equals(s.getAccountSalonId()))
                .toList();
        List<Subscription> live = all.stream().filter(s -> BillingService.live(s, grace)).toList();

        Map<String, Long> activeBySegment = new LinkedHashMap<>();
        for (String seg : List.of("B2B", "B2C", "STUDIO_MEMBERSHIP")) activeBySegment.put(seg, 0L);
        // Monthly recurring revenue in cents, per currency and segment (trials are not counted).
        Map<String, Map<String, Long>> mrr = new TreeMap<>();
        Map<Long, Map<String, Object>> byPlan = new LinkedHashMap<>();
        for (Subscription s : live) {
            String seg = segment(s);
            activeBySegment.merge(seg, 1L, Long::sum);
            SubscriptionPlan plan = planById.get(s.getPlanId());
            long monthly = plan == null || s.getStatus() == Subscription.Status.TRIALING ? 0 : monthlyCents(plan, s);
            String cur = plan == null ? "usd" : plan.getCurrency();
            if (monthly > 0) mrr.computeIfAbsent(cur, c -> new LinkedHashMap<>()).merge(seg, monthly, Long::sum);
            Map<String, Object> row = byPlan.computeIfAbsent(s.getPlanId(), id -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("planId", id);
                m.put("name", plan != null ? plan.getName() : s.getPlanName());
                m.put("audience", s.getAudience());
                m.put("segment", seg);
                m.put("studio", plan != null && plan.getSalonId() != null ? salonNames.get(plan.getSalonId()) : null);
                m.put("currency", cur);
                m.put("active", 0L);
                m.put("trialing", 0L);
                m.put("pastDue", 0L);
                m.put("manual", 0L);
                m.put("seats", 0L);
                m.put("mrrCents", 0L);
                return m;
            });
            row.merge("active", 1L, (a, b) -> (Long) a + (Long) b);
            if (s.getStatus() == Subscription.Status.TRIALING) row.merge("trialing", 1L, (a, b) -> (Long) a + (Long) b);
            if (s.getStatus() == Subscription.Status.PAST_DUE) row.merge("pastDue", 1L, (a, b) -> (Long) a + (Long) b);
            if (s.getStatus() == Subscription.Status.MANUAL) row.merge("manual", 1L, (a, b) -> (Long) a + (Long) b);
            row.merge("seats", (long) (s.getSeats() == null ? 1 : s.getSeats()), (a, b) -> (Long) a + (Long) b);
            row.merge("mrrCents", monthly, (a, b) -> (Long) a + (Long) b);
        }

        List<Map<String, Object>> mrrRows = new ArrayList<>();
        mrr.forEach((cur, segs) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("currency", cur);
            m.put("b2bCents", segs.getOrDefault("B2B", 0L));
            m.put("b2cCents", segs.getOrDefault("B2C", 0L));
            m.put("studioMembershipCents", segs.getOrDefault("STUDIO_MEMBERSHIP", 0L));
            // Studio memberships are paid into the studios' own Stripe, so they aren't platform revenue.
            m.put("platformCents", segs.getOrDefault("B2B", 0L) + segs.getOrDefault("B2C", 0L));
            mrrRows.add(m);
        });

        Map<LocalDate, long[]> days = emptyDays(from, to, 2);
        long newCount = 0, cancelledCount = 0;
        for (Subscription s : all) {
            if (in(s.getCreatedAt(), start, end)) {
                days.get(s.getCreatedAt().toLocalDate())[0]++;
                newCount++;
            }
            if (s.getStatus() == Subscription.Status.CANCELED && in(s.getUpdatedAt(), start, end)) {
                days.get(s.getUpdatedAt().toLocalDate())[1]++;
                cancelledCount++;
            }
        }
        List<Map<String, Object>> series = new ArrayList<>();
        days.forEach((d, v) -> series.add(Map.of("date", d.toString(), "new", v[0], "cancelled", v[1])));

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("active", live.size());
        kpis.put("b2b", activeBySegment.get("B2B"));
        kpis.put("b2c", activeBySegment.get("B2C"));
        kpis.put("studioMemberships", activeBySegment.get("STUDIO_MEMBERSHIP"));
        kpis.put("platformMemberships", live.stream().filter(s -> s.getAudience() == Audience.CLIENT && s.getAccountSalonId() == null).count());
        kpis.put("trialing", live.stream().filter(s -> s.getStatus() == Subscription.Status.TRIALING).count());
        kpis.put("pastDue", live.stream().filter(s -> s.getStatus() == Subscription.Status.PAST_DUE).count());
        kpis.put("manual", live.stream().filter(s -> s.getStatus() == Subscription.Status.MANUAL).count());
        kpis.put("newInRange", newCount);
        kpis.put("cancelledInRange", cancelledCount);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kpis", kpis);
        m.put("mrr", mrrRows);
        m.put("byPlan", byPlan.values().stream()
                .sorted(Comparator.comparing((Map<String, Object> x) -> (Long) x.get("mrrCents")).reversed()).toList());
        m.put("series", series);
        return m;
    }

    /** What one subscription brings in per month, in cents (yearly plans divided by 12). */
    static long monthlyCents(SubscriptionPlan plan, Subscription s) {
        long cents = plan.getPriceCents() == null ? 0 : plan.getPriceCents();
        if (plan.getSeatPricing() == SubscriptionPlan.SeatPricing.PER_SEAT) cents *= Math.max(1, s.getSeats() == null ? 1 : s.getSeats());
        return plan.getInterval() == SubscriptionPlan.Interval.YEAR ? Math.round(cents / 12.0) : cents;
    }

    // ------------------------------------------------------------------ studio payments

    private Map<String, Object> studioPayments(LocalDate from, LocalDate to, LocalDateTime start, LocalDateTime end,
                                               Long salonId, Map<Long, String> salonNames) {
        List<Booking> list = bookings.findAll().stream()
                .filter(b -> salonId == null || salonId.equals(b.getSalonId()))
                .filter(b -> b.getPaymentStatus() != null || b.getMemberDiscountPercent() != null)
                .toList();
        Map<Long, Map<String, Object>> perStudio = new TreeMap<>(Comparator.nullsLast(Comparator.naturalOrder()));
        Map<LocalDate, double[]> days = emptyDaysD(from, to);
        double paidTotal = 0, discountTotal = 0, cashTotal = 0;
        long paidCount = 0, pendingCount = 0, expiredCount = 0, noShowKept = 0;
        for (Booking b : list) {
            Map<String, Object> row = perStudio.computeIfAbsent(b.getSalonId(), id -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("salonId", id);
                m.put("studio", id == null ? "No studio" : salonNames.getOrDefault(id, b.getSalonName()));
                m.put("paidCount", 0L);
                m.put("paidAmount", 0.0);
                m.put("cashAmount", 0.0);
                m.put("pending", 0L);
                m.put("expired", 0L);
                m.put("noShowDepositsKept", 0L);
                m.put("noShowAmountKept", 0.0);
                m.put("memberDiscounts", 0.0);
                return m;
            });
            double due = b.getPaidAmount() != null ? b.getPaidAmount() : b.getAmountDue() == null ? 0 : b.getAmountDue();
            if ("PAID".equals(b.getPaymentStatus()) && in(b.getPaidAt(), start, end)) {
                double cash = b.getCashAmount() != null ? b.getCashAmount() : "CASH".equals(b.getPaymentMethod()) ? due : 0;
                if (cash > 0) {
                    add(row, "cashAmount", cash);
                    cashTotal += cash;
                }
                add(row, "paidCount", 1L);
                add(row, "paidAmount", due);
                days.get(b.getPaidAt().toLocalDate())[0] += due;
                paidTotal += due;
                paidCount++;
                if (b.isNoShow()) {
                    add(row, "noShowDepositsKept", 1L);
                    add(row, "noShowAmountKept", due);
                    noShowKept++;
                }
            }
            if ("PENDING".equals(b.getPaymentStatus()) && in(b.getCreatedAt(), start, end)) {
                add(row, "pending", 1L);
                pendingCount++;
            }
            if ("EXPIRED".equals(b.getPaymentStatus()) && in(b.getCreatedAt(), start, end)) {
                add(row, "expired", 1L);
                expiredCount++;
            }
            if (b.getMemberDiscountPercent() != null && b.getListPrice() != null && in(b.getCreatedAt(), start, end)
                    && b.getStatus() != Booking.Status.CANCELLED) {
                double off = round2(b.getListPrice() - b.getPrice());
                add(row, "memberDiscounts", off);
                discountTotal += off;
            }
        }
        perStudio.values().forEach(r -> {
            r.put("paidAmount", round2((Double) r.get("paidAmount")));
            r.put("cashAmount", round2((Double) r.get("cashAmount")));
            r.put("noShowAmountKept", round2((Double) r.get("noShowAmountKept")));
            r.put("memberDiscounts", round2((Double) r.get("memberDiscounts")));
        });
        List<Map<String, Object>> series = new ArrayList<>();
        days.forEach((d, v) -> series.add(Map.of("date", d.toString(), "paid", round2(v[0]))));

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("paidAmount", round2(paidTotal));
        kpis.put("paidCount", paidCount);
        kpis.put("cashAmount", round2(cashTotal));
        kpis.put("pending", pendingCount);
        kpis.put("expired", expiredCount);
        kpis.put("noShowDepositsKept", noShowKept);
        kpis.put("memberDiscounts", round2(discountTotal));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kpis", kpis);
        m.put("byStudio", perStudio.values().stream()
                .filter(r -> (Long) r.get("paidCount") + (Long) r.get("pending") + (Long) r.get("expired") > 0
                        || (Double) r.get("memberDiscounts") > 0)
                .sorted(Comparator.comparing((Map<String, Object> r) -> (Double) r.get("paidAmount")).reversed()).toList());
        m.put("series", series);
        return m;
    }

    // ------------------------------------------------------------------ growth and usage

    private Map<String, Object> growth(LocalDate from, LocalDate to, LocalDateTime start, LocalDateTime end,
                                       Long salonId, Map<Long, String> salonNames) {
        List<Role> roles = List.of(Role.ROLE_CLIENT, Role.ROLE_STYLIST, Role.ROLE_STUDENT, Role.ROLE_MANAGER, Role.ROLE_ADMIN);
        List<User> everyone = users.findAll().stream()
                .filter(u -> salonId == null || (u.getSalon() != null && salonId.equals(u.getSalon().getSalonId())))
                .toList();
        Map<LocalDate, long[]> signupDays = emptyDays(from, to, roles.size());
        Map<String, Long> signupsByRole = new LinkedHashMap<>();
        Map<String, Long> totalByRole = new LinkedHashMap<>();
        for (Role r : roles) {
            signupsByRole.put(label(r), 0L);
            totalByRole.put(label(r), 0L);
        }
        for (User u : everyone) {
            Role r = mainRole(u);
            if (r == null) continue;
            totalByRole.merge(label(r), 1L, Long::sum);
            if (in(u.getCreatedAt(), start, end)) {
                signupsByRole.merge(label(r), 1L, Long::sum);
                signupDays.get(u.getCreatedAt().toLocalDate())[roles.indexOf(r)]++;
            }
        }
        List<Map<String, Object>> signupSeries = new ArrayList<>();
        signupDays.forEach((d, v) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("date", d.toString());
            for (int i = 0; i < roles.size(); i++) m.put(label(roles.get(i)), v[i]);
            signupSeries.add(m);
        });

        Set<Long> ids = everyone.stream().map(User::getUserId).collect(Collectors.toSet());
        long activeUsers = devices.findAll().stream()
                .filter(d -> in(d.getLastLoginAt(), start, end) && d.getUser() != null && ids.contains(d.getUser().getUserId()))
                .map(d -> d.getUser().getUserId()).distinct().count();

        // Consultations
        Map<LocalDate, long[]> consultDays = emptyDays(from, to, 3);
        Map<String, Long> bySource = new LinkedHashMap<>(Map.of("AI", 0L, "MANUAL", 0L));
        Map<String, Long> perSalon = new TreeMap<>();
        long consultTotal = 0, practice = 0, signed = 0;
        for (ConsultationRecord c : consultations.findAll()) {
            if (!in(c.getCreatedAt(), start, end)) continue;
            if (salonId != null && !salonId.equals(c.getSalonId())) continue;
            JsonNode p = payload(c);
            if (p.path("practice").asBoolean(false)) {
                practice++;
                consultDays.get(c.getCreatedAt().toLocalDate())[2]++;
                continue;
            }
            consultTotal++;
            if (c.getSignedAt() != null) signed++;
            String src = "MANUAL".equals(p.path("analysisSource").asText("")) ? "MANUAL" : "AI";
            bySource.merge(src, 1L, Long::sum);
            consultDays.get(c.getCreatedAt().toLocalDate())[src.equals("AI") ? 0 : 1]++;
            perSalon.merge(c.getSalonId() == null ? "No studio" : salonNames.getOrDefault(c.getSalonId(), "Studio"), 1L, Long::sum);
        }
        List<Map<String, Object>> consultSeries = new ArrayList<>();
        consultDays.forEach((d, v) -> consultSeries.add(Map.of("date", d.toString(), "ai", v[0], "manual", v[1], "practice", v[2])));

        // Bookings
        Map<LocalDate, long[]> bookingDays = emptyDays(from, to, 2);
        long bookingTotal = 0, completed = 0, cancelled = 0, noShows = 0;
        for (Booking b : bookings.findAll()) {
            if (!in(b.getCreatedAt(), start, end)) continue;
            if (salonId != null && !salonId.equals(b.getSalonId())) continue;
            bookingTotal++;
            bookingDays.get(b.getCreatedAt().toLocalDate())[b.getStatus() == Booking.Status.CANCELLED ? 1 : 0]++;
            if (b.getStatus() == Booking.Status.COMPLETED) completed++;
            if (b.getStatus() == Booking.Status.CANCELLED) cancelled++;
            if (b.isNoShow()) noShows++;
        }
        List<Map<String, Object>> bookingSeries = new ArrayList<>();
        bookingDays.forEach((d, v) -> bookingSeries.add(Map.of("date", d.toString(), "booked", v[0], "cancelled", v[1])));

        Map<String, Object> kpis = new LinkedHashMap<>();
        kpis.put("totalUsers", everyone.size());
        kpis.put("newUsers", signupsByRole.values().stream().mapToLong(Long::longValue).sum());
        kpis.put("activeUsers", activeUsers);
        kpis.put("consultations", consultTotal);
        kpis.put("signedConsultations", signed);
        kpis.put("practiceConsultations", practice);
        kpis.put("bookings", bookingTotal);
        kpis.put("completedBookings", completed);
        kpis.put("cancelledBookings", cancelled);
        kpis.put("noShows", noShows);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kpis", kpis);
        m.put("usersByRole", totalByRole);
        m.put("signupsByRole", signupsByRole);
        m.put("signupSeries", signupSeries);
        m.put("consultationsBySource", bySource);
        m.put("consultationsBySalon", perSalon.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(e -> Map.of("studio", e.getKey(), "count", e.getValue())).toList());
        m.put("consultationSeries", consultSeries);
        m.put("bookingSeries", bookingSeries);
        return m;
    }

    // ------------------------------------------------------------------ helpers

    static String label(Role r) {
        return switch (r) {
            case ROLE_CLIENT -> "clients";
            case ROLE_STYLIST -> "stylists";
            case ROLE_STUDENT -> "students";
            case ROLE_MANAGER -> "managers";
            case ROLE_ADMIN -> "admins";
        };
    }

    /** The role a person signed up as: their highest role (a manager who also styles counts as a manager). */
    static Role mainRole(User u) {
        Set<Role> rs = u.getRoles() == null ? Set.of() : u.getRoles();
        for (Role r : List.of(Role.ROLE_ADMIN, Role.ROLE_MANAGER, Role.ROLE_STYLIST, Role.ROLE_STUDENT, Role.ROLE_CLIENT)) {
            if (rs.contains(r)) return r;
        }
        return u.getActiveRole();
    }

    private static JsonNode payload(ConsultationRecord c) {
        try {
            return c.getPayload() == null ? JSON.createObjectNode() : JSON.readTree(c.getPayload());
        } catch (RuntimeException e) {
            return JSON.createObjectNode();
        }
    }

    private static boolean in(LocalDateTime t, LocalDateTime start, LocalDateTime end) {
        return t != null && !t.isBefore(start) && t.isBefore(end);
    }

    private static Map<LocalDate, long[]> emptyDays(LocalDate from, LocalDate to, int width) {
        Map<LocalDate, long[]> m = new LinkedHashMap<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) m.put(d, new long[width]);
        return m;
    }

    private static Map<LocalDate, double[]> emptyDaysD(LocalDate from, LocalDate to) {
        Map<LocalDate, double[]> m = new LinkedHashMap<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) m.put(d, new double[1]);
        return m;
    }

    @SuppressWarnings("unchecked")
    private static void add(Map<String, Object> row, String key, Object v) {
        if (v instanceof Long l) row.merge(key, l, (a, b) -> (Long) a + (Long) b);
        else row.merge(key, v, (a, b) -> (Double) a + (Double) b);
    }

    private static double round2(double v) {
        return Math.round(v * 100) / 100.0;
    }
}
