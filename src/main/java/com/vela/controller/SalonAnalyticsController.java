package com.vela.controller;

import com.vela.config.UsTimeZones;
import com.vela.entity.ConsultationRecord;
import com.vela.entity.Salon;
import com.vela.model.response.ApiResponse;
import com.vela.repository.ConsultationRecordRepository;
import com.vela.repository.SalonRepository;
import com.vela.security.AccessRules;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Salon analytics for managers (their salon) and admins (any salon, or all with no salonId).
 * Counts are computed from stored consultations; days are the salon's local days.
 */
@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
public class SalonAnalyticsController {

    private final ConsultationRecordRepository consultations;
    private final SalonRepository salons;
    private final AccessRules accessRules;
    private final ObjectProvider<JsonMapper> jsonMapper;

    @GetMapping("/salon")
    @PreAuthorize("hasAuthority('ROLE_ADMIN') or hasAuthority('PERM_ANALYTICS_VIEW')")
    @Transactional(readOnly = true)
    public ResponseEntity<ApiResponse<Map<String, Object>>> salonAnalytics(
            @RequestParam(name = "salonId", required = false) Long salonId,
            @RequestParam(name = "days", defaultValue = "30") int days) {

        Long scope = accessRules.salonScope(); // null = admin
        Long effectiveSalon = scope != null ? scope : salonId;
        if (scope != null && salonId != null && !scope.equals(salonId)) {
            accessRules.requireSalonAccess(salonId); // throws for another salon
        }
        int span = Math.max(1, Math.min(days, 365));

        Salon salon = effectiveSalon != null ? salons.findById(effectiveSalon).orElse(null) : null;
        ZoneId zone = ZoneId.of(UsTimeZones.orDefault(salon != null ? salon.getTimeZone() : null));
        LocalDate today = LocalDate.now(zone);
        LocalDate from = today.minusDays(span - 1L);

        List<ConsultationRecord> rows = effectiveSalon != null
                ? consultations.findBySalonIdOrderByCreatedAtDesc(effectiveSalon)
                : consultations.findAllByOrderByCreatedAtDesc();

        JsonMapper json = jsonMapper.getIfAvailable(() -> JsonMapper.builder().build());
        List<Visit> visits = rows.stream()
                .map(r -> Visit.of(r, zone, json))
                .filter(v -> v != null && !v.day.isBefore(from) && !v.day.isAfter(today))
                .toList();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("salonId", effectiveSalon);
        out.put("salonName", salon != null ? salon.getName() : "All salons");
        out.put("timeZone", zone.getId());
        out.put("days", span);
        out.put("from", from.toString());
        out.put("to", today.toString());
        out.put("totals", totals(visits));
        out.put("daily", daily(visits, from, today));
        out.put("topConflicts", topConflicts(visits));
        out.put("stylists", stylists(visits));
        out.put("supervision", supervision(visits));
        return ResponseEntity.ok(ApiResponse.ok(out, "Salon analytics"));
    }

    // ------------------------------------------------------------------ aggregates

    private static Map<String, Object> totals(List<Visit> v) {
        Map<String, Object> m = new LinkedHashMap<>();
        long signed = v.stream().filter(x -> x.signed).count();
        m.put("consultations", v.size());
        m.put("signed", signed);
        m.put("signRate", v.isEmpty() ? null : round1(100.0 * signed / v.size()));
        m.put("avgClarity", avg(v.stream().map(x -> x.clarity)));
        m.put("avgClientConfidence", avg(v.stream().map(x -> x.clientConfidence)));
        m.put("avgProConfidence", avg(v.stream().map(x -> x.proConfidence)));
        m.put("avgDurationMinutes", avg(v.stream().map(x -> x.duration)));
        m.put("signedServiceValue", round2(v.stream().filter(x -> x.signed).mapToDouble(x -> x.price).sum()));
        m.put("withCriticalConflict", v.stream().filter(x -> x.conflicts.stream().anyMatch(c -> c.critical)).count());
        return m;
    }

    private static List<Map<String, Object>> daily(List<Visit> v, LocalDate from, LocalDate to) {
        Map<LocalDate, List<Visit>> byDay = v.stream().collect(Collectors.groupingBy(x -> x.day));
        List<Map<String, Object>> out = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            List<Visit> dayVisits = byDay.getOrDefault(d, List.of());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("date", d.toString());
            m.put("consultations", dayVisits.size());
            m.put("avgClarity", avg(dayVisits.stream().map(x -> x.clarity)));
            out.add(m);
        }
        return out;
    }

    private static List<Map<String, Object>> topConflicts(List<Visit> v) {
        Map<String, long[]> counts = new HashMap<>(); // title -> [count, critical]
        for (Visit x : v) {
            for (Conflict c : x.conflicts) {
                long[] cnt = counts.computeIfAbsent(c.title, k -> new long[2]);
                cnt[0]++;
                if (c.critical) cnt[1]++;
            }
        }
        return counts.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]))
                .limit(6)
                .map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("title", e.getKey());
                    m.put("count", e.getValue()[0]);
                    m.put("critical", e.getValue()[1]);
                    return m;
                }).toList();
    }

    private static List<Map<String, Object>> stylists(List<Visit> v) {
        return v.stream().collect(Collectors.groupingBy(x -> x.professional, LinkedHashMap::new, Collectors.toList()))
                .entrySet().stream()
                .map(e -> {
                    List<Visit> s = e.getValue();
                    long signed = s.stream().filter(x -> x.signed).count();
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", e.getKey());
                    m.put("consultations", s.size());
                    m.put("avgClarity", avg(s.stream().map(x -> x.clarity)));
                    m.put("avgClientConfidence", avg(s.stream().map(x -> x.clientConfidence)));
                    m.put("signRate", round1(100.0 * signed / s.size()));
                    return m;
                })
                .sorted((a, b) -> Integer.compare((int) b.get("consultations"), (int) a.get("consultations")))
                .toList();
    }

    private static Map<String, Object> supervision(List<Visit> v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentConsultations", v.stream().filter(x -> x.supervision != null).count());
        m.put("approved", v.stream().filter(x -> "APPROVED".equals(x.supervision)).count());
        m.put("waiting", v.stream().filter(x -> "REQUESTED".equals(x.supervision)).count());
        m.put("sentBack", v.stream().filter(x -> "REJECTED".equals(x.supervision)).count());
        return m;
    }

    private static Double avg(java.util.stream.Stream<Double> values) {
        DoubleSummaryStatistics s = values.filter(Objects::nonNull).mapToDouble(Double::doubleValue).summaryStatistics();
        return s.getCount() == 0 ? null : round1(s.getAverage());
    }

    private static double round1(double d) {
        return Math.round(d * 10.0) / 10.0;
    }

    private static double round2(double d) {
        return Math.round(d * 100.0) / 100.0;
    }

    // ------------------------------------------------------------------ one consultation, flattened

    private record Conflict(String title, boolean critical) {}

    private record Visit(LocalDate day, boolean signed, String professional, Double clarity, Double clientConfidence,
                         Double proConfidence, Double duration, double price, List<Conflict> conflicts,
                         String supervision) {

        @SuppressWarnings("unchecked")
        static Visit of(ConsultationRecord r, ZoneId zone, JsonMapper json) {
            Map<String, Object> p;
            try {
                p = json.readValue(r.getPayload(), Map.class);
            } catch (JacksonException e) {
                return null;
            }
            // Students' practice consultations with a sample client never count in salon analytics.
            if (Boolean.TRUE.equals(p.get("practice"))) return null;
            LocalDateTime utc = r.getSignedAt() != null ? r.getSignedAt() : r.getCreatedAt();
            if (utc == null) return null;
            LocalDate day = utc.atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDate();
            String professional = r.getSignedByName() != null ? r.getSignedByName()
                    : Objects.toString(p.get("stylistName"), "Unassigned");
            List<Conflict> conflicts = new ArrayList<>();
            if (p.get("conflicts") instanceof List<?> list) {
                for (Object o : list) {
                    if (o instanceof Map<?, ?> c && c.get("title") != null) {
                        conflicts.add(new Conflict(c.get("title").toString().trim(),
                                "critical".equalsIgnoreCase(Objects.toString(c.get("severity"), ""))));
                    }
                }
            }
            return new Visit(day, r.getSignedAt() != null, professional, num(p.get("clarityScore")),
                    num(p.get("clientConfidence")), num(p.get("proConfidence")), num(p.get("durationMinutes")),
                    Optional.ofNullable(num(p.get("servicePrice"))).orElse(0.0), conflicts, r.getSupervisionStatus());
        }

        private static Double num(Object o) {
            return o instanceof Number n ? n.doubleValue() : null;
        }
    }
}
