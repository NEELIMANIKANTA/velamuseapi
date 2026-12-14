package com.vela.ai;

import com.vela.entity.AiProviderConfig;
import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.repository.AiProviderConfigRepository;
import com.vela.repository.SalonRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Records every request to the AI provider and reports usage: totals, by day, by person and by studio.
 * Admins see every studio; a manager sees their own studio. Admins set the prices on the AI usage page: what the key
 * costs per million tokens (estimated cost) and the price per analysis (what studios are charged). Until set, the
 * token prices fall back to VELA_AI_PRICE_INPUT_PER_MILLION / VELA_AI_PRICE_OUTPUT_PER_MILLION (US dollars).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiUsageService {

    private final AiUsageRepository usage;
    private final SalonRepository salons;
    private final AccessRules access;
    private final AiProviderConfigRepository configs;

    /** Fallback when an admin hasn't set prices yet (server settings, US dollars). */
    @Value("${vela.ai.price.input-per-million:0}")
    private double defaultInputPrice;

    @Value("${vela.ai.price.output-per-million:0}")
    private double defaultOutputPrice;

    /** Prices used by one report. */
    private record Rates(double input, double output, double analysis) {
    }

    public record Prices(Double inputPerMillion, Double outputPerMillion, Double perAnalysis) {
    }

    private AiProviderConfig config() {
        return configs.findById(AiProviderConfig.SINGLETON_ID)
                .orElseGet(() -> AiProviderConfig.builder().id(AiProviderConfig.SINGLETON_ID).build());
    }

    private static double nz(Double v, double fallback) {
        return v == null ? fallback : v;
    }

    /** Admins set the token prices and the price per analysis. */
    @Transactional
    public Map<String, Object> savePrices(Prices in) {
        if (!AccessRules.isAdmin(access.current())) throw new AccessDeniedException("Only admins can set AI prices");
        for (Double v : new Double[]{in.inputPerMillion(), in.outputPerMillion(), in.perAnalysis()}) {
            if (v != null && (v < 0 || v > 100_000)) throw new IllegalArgumentException("Prices must be between 0 and 100,000");
        }
        AiProviderConfig c = config();
        c.setPriceInputPerMillion(in.inputPerMillion());
        c.setPriceOutputPerMillion(in.outputPerMillion());
        c.setPricePerAnalysis(in.perAnalysis());
        c.setUpdatedAt(LocalDateTime.now());
        configs.save(c);
        return pricesView(c);
    }

    private Map<String, Object> pricesView(AiProviderConfig c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("inputPerMillion", nz(c.getPriceInputPerMillion(), defaultInputPrice));
        m.put("outputPerMillion", nz(c.getPriceOutputPerMillion(), defaultOutputPrice));
        m.put("perAnalysis", nz(c.getPricePerAnalysis(), 0));
        m.put("set", nz(c.getPriceInputPerMillion(), defaultInputPrice) > 0 || nz(c.getPriceOutputPerMillion(), defaultOutputPrice) > 0);
        m.put("charging", nz(c.getPricePerAnalysis(), 0) > 0);
        return m;
    }

    /** Saves one request on its own, so a failed analysis is still counted and the analysis never fails because of it. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(AiUsage u) {
        try {
            if (u.getError() != null && u.getError().length() > 300) u.setError(u.getError().substring(0, 300));
            usage.save(u);
        } catch (RuntimeException e) {
            log.debug("Could not record AI usage: {}", e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public Map<String, Object> report(int days, Long salonFilter) {
        UserPrincipal p = access.current();
        boolean admin = AccessRules.isAdmin(p);
        if (!admin && !AccessRules.can(p, com.vela.roles.Permission.ANALYTICS_VIEW)) throw new AccessDeniedException("Your role doesn't allow seeing AI usage");
        Long salon = admin ? salonFilter : p.getSalonId();
        int span = Math.max(1, Math.min(days, 365));
        AiProviderConfig cfg = config();
        Rates rates = new Rates(nz(cfg.getPriceInputPerMillion(), defaultInputPrice),
                nz(cfg.getPriceOutputPerMillion(), defaultOutputPrice), nz(cfg.getPricePerAnalysis(), 0));
        LocalDate first = LocalDate.now().minusDays(span - 1L);
        List<AiUsage> rows = usage.findByCreatedAtGreaterThanEqualOrderByCreatedAtDesc(first.atStartOfDay()).stream()
                .filter(u -> salon == null || salon.equals(u.getSalonId()))
                .toList();
        Map<Long, String> salonNames = salons.findAll().stream().collect(Collectors.toMap(Salon::getSalonId, Salon::getName, (a, b) -> a));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("days", span);
        out.put("from", first.toString());
        out.put("to", LocalDate.now().toString());
        out.put("salonId", salon);
        out.put("totals", totals(rows, rates));
        out.put("prices", pricesView(cfg));

        // Every day in the period, including days without requests (for the chart).
        Map<LocalDate, List<AiUsage>> perDay = rows.stream().collect(Collectors.groupingBy(u -> u.getCreatedAt().toLocalDate()));
        List<Map<String, Object>> byDay = new ArrayList<>();
        for (LocalDate d = first; !d.isAfter(LocalDate.now()); d = d.plusDays(1)) {
            List<AiUsage> l = perDay.getOrDefault(d, List.of());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("date", d.toString());
            m.put("calls", l.size());
            m.put("tokens", sum(l, AiUsage::getTotalTokens));
            byDay.add(m);
        }
        out.put("byDay", byDay);

        out.put("byUser", rows.stream().collect(Collectors.groupingBy(u -> u.getUserId() == null ? -1L : u.getUserId(), LinkedHashMap::new, Collectors.toList()))
                .values().stream().map(l -> {
                    AiUsage last = l.get(0); // newest first
                    Map<String, Object> m = new LinkedHashMap<>(totals(l, rates));
                    m.put("userId", last.getUserId());
                    m.put("name", last.getUserName());
                    m.put("email", last.getUserEmail());
                    m.put("role", last.getRole());
                    m.put("salonName", last.getSalonId() == null ? null : salonNames.get(last.getSalonId()));
                    m.put("lastUsed", last.getCreatedAt());
                    return m;
                })
                .sorted(Comparator.comparing((Map<String, Object> m) -> ((Number) m.get("totalTokens")).longValue()).reversed())
                .toList());

        out.put("bySalon", rows.stream().collect(Collectors.groupingBy(u -> u.getSalonId() == null ? -1L : u.getSalonId()))
                .entrySet().stream().map(e -> {
                    Map<String, Object> m = new LinkedHashMap<>(totals(e.getValue(), rates));
                    m.put("salonId", e.getKey() < 0 ? null : e.getKey());
                    m.put("name", e.getKey() < 0 ? "No studio" : salonNames.getOrDefault(e.getKey(), "Studio " + e.getKey()));
                    return m;
                })
                .sorted(Comparator.comparing((Map<String, Object> m) -> ((Number) m.get("totalTokens")).longValue()).reversed())
                .toList());

        out.put("recent", rows.stream().limit(25).map(u -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("at", u.getCreatedAt());
            m.put("name", u.getUserName());
            m.put("role", u.getRole());
            m.put("salonName", u.getSalonId() == null ? null : salonNames.get(u.getSalonId()));
            m.put("purpose", u.getPurpose());
            m.put("model", u.getModel());
            m.put("totalTokens", u.getTotalTokens());
            m.put("durationMs", u.getDurationMs());
            m.put("success", u.getSuccess());
            m.put("error", u.getError());
            return m;
        }).toList());
        return out;
    }

    private static Map<String, Object> totals(List<AiUsage> l, Rates r) {
        long in = sum(l, AiUsage::getPromptTokens);
        long outTok = sum(l, AiUsage::getOutputTokens);
        long total = sum(l, AiUsage::getTotalTokens);
        long failed = l.stream().filter(u -> !Boolean.TRUE.equals(u.getSuccess())).count();
        OptionalDouble avg = l.stream().filter(u -> u.getDurationMs() != null && Boolean.TRUE.equals(u.getSuccess()))
                .mapToLong(AiUsage::getDurationMs).average();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("calls", l.size());
        m.put("failed", failed);
        m.put("promptTokens", in);
        m.put("outputTokens", outTok);
        m.put("totalTokens", total);
        m.put("avgSeconds", avg.isPresent() ? Math.round(avg.getAsDouble() / 100.0) / 10.0 : null);
        m.put("estimatedCost", r.input() > 0 || r.output() > 0
                ? Math.round((in * r.input() + Math.max(outTok, total - in) * r.output()) / 1_000_000.0 * 10_000.0) / 10_000.0 : null); // thinking tokens bill as output
        // Charged: successful consultation analyses x the price per analysis (key tests are free).
        long analyses = l.stream().filter(u -> Boolean.TRUE.equals(u.getSuccess()) && "CONSULTATION".equals(u.getPurpose())).count();
        m.put("analyses", analyses);
        m.put("charged", r.analysis() > 0 ? Math.round(analyses * r.analysis() * 100.0) / 100.0 : null);
        return m;
    }

    private static long sum(List<AiUsage> l, java.util.function.Function<AiUsage, Integer> f) {
        return l.stream().map(f).filter(Objects::nonNull).mapToLong(Integer::longValue).sum();
    }
}
