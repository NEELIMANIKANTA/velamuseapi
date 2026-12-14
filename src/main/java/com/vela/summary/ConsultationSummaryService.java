package com.vela.summary;

import com.vela.billing.BillingService;
import com.vela.entity.ConsultationRecord;
import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.mail.EmailService;
import com.vela.notify.SmsSender;
import com.vela.repository.ConsultationRecordRepository;
import com.vela.repository.SalonRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * The client's summary of a signed consultation: the services, the agreed plan, colour formula, aftercare
 * and who signed. Staff can open it to print or save as a PDF, email it to the client, or text the client
 * a secure link. The link page shows only what the client agreed to and the stylist's notes for them (never the
 * internal formula or photo notes) and expires.
 */
@Service
@RequiredArgsConstructor
public class ConsultationSummaryService {

    static final int LINK_DAYS = 30;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Map<String, String> BUCKET_TITLES = linked(
            "serviceToday", "Agreed service today",
            "targetShape", "Target shape & framing",
            "maintenance", "Maintenance commitment",
            "atHomeRoutine", "At-home daily routine",
            "roadmap", "Multi-session roadmap",
            "investment", "Investment & chair time");

    private final ConsultationRecordRepository consultations;
    private final ConsultationShareRepository shares;
    private final SalonRepository salons;
    private final AccessRules access;
    private final EmailService email;
    private final SmsSender sms;
    private final BillingService billing;
    private final JsonMapper json = JsonMapper.builder().build();

    public record EmailInput(String to) {}

    public record TextInput(String phone, String countryCode) {}

    // ------------------------------------------------------------------ access

    private static boolean staff(UserPrincipal p) {
        return AccessRules.has(p, Role.ROLE_MANAGER) || AccessRules.has(p, Role.ROLE_STYLIST) || AccessRules.has(p, Role.ROLE_STUDENT);
    }

    /** Signed consultations only; staff of the salon, the client it belongs to, or an admin. */
    private ConsultationRecord signedFor(String id, boolean staffOnly) {
        UserPrincipal p = access.current();
        ConsultationRecord r = consultations.findById(id == null ? "" : id)
                .orElseThrow(() -> new IllegalArgumentException("Consultation not found"));
        boolean ok = AccessRules.isAdmin(p)
                || (staff(p) && Objects.equals(p.getSalonId(), r.getSalonId()))
                || (!staffOnly && r.getClientEmail() != null && r.getClientEmail().equalsIgnoreCase(p.getUsername()));
        if (!ok) throw new AccessDeniedException("You can't share this consultation");
        if (r.getSignedAt() == null) {
            throw new IllegalArgumentException("The summary is ready once the client and stylist have signed the consultation");
        }
        return r;
    }

    // ------------------------------------------------------------------ staff and client actions

    /** The summary, for people signed in (the print / PDF page). */
    @Transactional(readOnly = true)
    public Map<String, Object> summary(String id) {
        return view(signedFor(id, false), null);
    }

    /** A new secure link (30 days), e.g. to open in a browser and print, or copy. */
    @Transactional
    public Map<String, Object> link(String id) {
        ConsultationRecord r = signedFor(id, false);
        return newLink(r, ConsultationShare.Channel.LINK, null);
    }

    @Transactional
    public Map<String, Object> emailIt(String id, EmailInput in) {
        ConsultationRecord r = signedFor(id, true);
        String to = in != null && in.to() != null && !in.to().isBlank() ? in.to().trim() : r.getClientEmail();
        if (to == null || !to.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) throw new IllegalArgumentException("Add the client's email address");
        if (to.toLowerCase(Locale.ROOT).endsWith("@walkin.local") || to.toLowerCase(Locale.ROOT).endsWith(".invalid")) {
            throw new IllegalArgumentException("This client has no real email address. Type one in, or text them a link instead.");
        }
        Map<String, Object> link = newLink(r, ConsultationShare.Channel.EMAIL, maskEmail(to));
        Map<String, Object> agreement = agreement(r);
        Salon salon = r.getSalonId() == null ? null : salons.findById(r.getSalonId()).orElse(null);
        Map<String, String> vars = new HashMap<>();
        vars.put("name", firstName(str(agreement.get("clientName"))));
        vars.put("salonName", salon != null && salon.getName() != null ? salon.getName() : "your salon");
        vars.put("date", dateText(r, salon, false));
        vars.put("services", String.join(", ", serviceNames(agreement)));
        String summary = str(agreement.get("clientSummary"));
        vars.put("clientSummary", summary == null ? "" : summary);
        vars.put("summaryLink", (String) link.get("url"));
        vars.put("days", String.valueOf(LINK_DAYS));
        if (!email.send(EmailService.CONSULTATION_SUMMARY, to, vars, r.getSalonId())) {
            throw new IllegalArgumentException("Email isn't set up yet. Ask your admin to set it up in Email settings, or text the link instead.");
        }
        link.put("sentTo", maskEmail(to));
        return link;
    }

    @Transactional
    public Map<String, Object> textIt(String id, TextInput in) {
        ConsultationRecord r = signedFor(id, true);
        Map<String, Object> agreement = agreement(r);
        String phone = in != null && in.phone() != null && !in.phone().isBlank() ? in.phone() : str(agreement.get("clientPhone"));
        String e164 = SmsSender.toE164(in == null ? null : in.countryCode(), phone);
        if (e164 == null) throw new IllegalArgumentException("Add the client's mobile number");
        if (!sms.enabled()) {
            throw new IllegalArgumentException("Text messages aren't set up yet. Email the summary, or copy the link instead.");
        }
        Salon salon = r.getSalonId() == null ? null : salons.findById(r.getSalonId()).orElse(null);
        Map<String, Object> link = newLink(r, ConsultationShare.Channel.TEXT, SmsSender.mask(e164));
        String body = "VELA MUSE: Your consultation summary from " + (salon != null && salon.getName() != null ? salon.getName() : "your salon")
                + ": " + link.get("url") + " (works for " + LINK_DAYS + " days) Reply STOP to opt out.";
        if (!sms.send(e164, body)) throw new IllegalArgumentException("That number can't get text messages. Check it and try again.");
        link.put("sentTo", SmsSender.mask(e164));
        return link;
    }

    /** Turns off every link of this consultation. */
    @Transactional
    public Map<String, Object> revoke(String id) {
        ConsultationRecord r = signedFor(id, true);
        int n = 0;
        for (ConsultationShare s : shares.findByConsultationIdOrderByCreatedAtDesc(r.getId())) {
            if (s.getRevokedAt() == null && s.getExpiresAt().isAfter(Instant.now())) {
                s.setRevokedAt(Instant.now());
                shares.save(s);
                n++;
            }
        }
        return Map.of("revoked", n);
    }

    /** What was sent and when (staff). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> history(String id) {
        ConsultationRecord r = signedFor(id, true);
        List<Map<String, Object>> out = new ArrayList<>();
        Instant now = Instant.now();
        for (ConsultationShare s : shares.findByConsultationIdOrderByCreatedAtDesc(r.getId())) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("channel", s.getChannel().name());
            m.put("sentTo", s.getSentTo());
            m.put("createdByName", s.getCreatedByName());
            m.put("createdAt", s.getCreatedAt());
            m.put("expiresAt", s.getExpiresAt());
            m.put("active", s.getRevokedAt() == null && s.getExpiresAt().isAfter(now));
            m.put("views", s.getViews());
            out.add(m);
        }
        return out;
    }

    // ------------------------------------------------------------------ the public link

    /** The summary for a link (no sign-in). Expired, turned-off and unknown links all get the same answer. */
    @Transactional
    public Map<String, Object> byToken(String token) {
        String t = token == null ? "" : token.trim();
        ConsultationShare s = t.length() < 20 ? null : shares.findByTokenHash(sha256(t)).orElse(null);
        if (s == null || s.getRevokedAt() != null || s.getExpiresAt().isBefore(Instant.now())) {
            throw new IllegalArgumentException("This summary link has expired or was turned off. Ask your salon to send a new one.");
        }
        ConsultationRecord r = consultations.findById(s.getConsultationId()).orElse(null);
        if (r == null || r.getSignedAt() == null) {
            throw new IllegalArgumentException("This summary link has expired or was turned off. Ask your salon to send a new one.");
        }
        s.setViews(s.getViews() + 1);
        s.setLastViewedAt(Instant.now());
        shares.save(s);
        return view(r, s.getExpiresAt());
    }

    // ------------------------------------------------------------------ building it

    private Map<String, Object> newLink(ConsultationRecord r, ConsultationShare.Channel channel, String sentTo) {
        UserPrincipal p = access.current();
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Instant now = Instant.now();
        ConsultationShare s = shares.save(ConsultationShare.builder()
                .consultationId(r.getId()).salonId(r.getSalonId()).tokenHash(sha256(token)).channel(channel).sentTo(sentTo)
                .createdByUserId(p.getUserId()).createdByName(p.getFullName())
                .createdAt(now).expiresAt(now.plus(Duration.ofDays(LINK_DAYS))).build());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("url", stripSlash(billing.webAddress()) + "/s/" + token);
        m.put("expiresAt", s.getExpiresAt());
        m.put("days", LINK_DAYS);
        return m;
    }

    /** What the client signed (falls back to the live record for older consultations). */
    private Map<String, Object> agreement(ConsultationRecord r) {
        Map<String, Object> signed = read(r.getSignedPayload());
        Map<String, Object> live = read(r.getPayload());
        if (signed.isEmpty()) return live;
        Map<String, Object> out = new HashMap<>(live);
        out.putAll(signed);
        return out;
    }

    private Map<String, Object> view(ConsultationRecord r, Instant linkExpires) {
        Map<String, Object> a = agreement(r);
        Salon salon = r.getSalonId() == null ? null : salons.findById(r.getSalonId()).orElse(null);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        Map<String, Object> sal = new LinkedHashMap<>();
        sal.put("name", salon != null ? salon.getName() : str(a.get("salonName")));
        sal.put("address", salon != null ? salon.getAddress() : null);
        sal.put("phone", salon != null ? salon.getPhone() : null);
        m.put("salon", sal);
        m.put("clientName", str(a.get("clientName")));
        m.put("date", dateText(r, salon, false));
        m.put("signedOn", dateText(r, salon, true));
        m.put("services", services(a));
        m.put("totalPrice", num(a.get("servicePrice")));
        m.put("totalMinutes", num(a.get("durationMinutes")));
        m.put("stylistName", firstNonBlank(r.getPerformerName(), str(a.get("stylistName")), r.getSignedByName()));
        m.put("approvedBy", "APPROVED".equals(r.getSupervisionStatus()) ? r.getSupervisorName() : null);
        m.put("clientSummary", str(a.get("clientSummary")));
        m.put("plan", buckets(a.get("summary")));
        m.put("agreedFormula", str(a.get("agreedFormula")));
        m.put("color", color(a));
        m.put("menCut", menCut(a.get("menCutDetails")));
        Map<String, Object> roller = map(a.get("rollerSet"));
        m.put("rollerSet", Boolean.TRUE.equals(roller.get("planned")) ? str(roller.get("expectations")) : null);
        m.put("whatToDoToday", str(a.get("whatToDoToday")));
        m.put("products", strings(a.get("prescribedProducts")));
        m.put("treatments", strings(a.get("treatmentSuggestions")));
        m.put("nutrition", strings(a.get("foodAndDietSuggestions")));
        m.put("maintenanceCycle", str(a.get("maintenanceCycle")));
        // written for the client at the end of the visit (the client's hair journey shows it too)
        m.put("stylistNotes", str(read(r.getPayload()).get("stylistConclusion")));
        m.put("risks", risks(a.get("conflicts")));
        Map<String, Object> signed = new LinkedHashMap<>();
        signed.put("clientSignerName", r.getClientSignerName());
        signed.put("professionalName", r.getSignedByName());
        signed.put("at", r.getSignedAt() == null ? null : r.getSignedAt().atZone(ZoneId.systemDefault()).toInstant());
        signed.put("fingerprint", r.getContentHash() == null ? null : r.getContentHash().substring(0, Math.min(16, r.getContentHash().length())));
        m.put("signed", signed);
        m.put("linkExpiresAt", linkExpires);
        return m;
    }

    static List<String> serviceNames(Map<String, Object> a) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> s : services(a)) out.add(String.valueOf(s.get("name")));
        return out;
    }

    /** The services of the visit: the "services" list, or the single "service" of older consultations. */
    static List<Map<String, Object>> services(Map<String, Object> a) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (a.get("services") instanceof List<?> l) {
            for (Object o : l) {
                Map<String, Object> s = o instanceof Map<?, ?> ? map(o) : Map.of("name", String.valueOf(o));
                String name = str(s.get("name"));
                if (name == null) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", name);
                row.put("price", num(s.get("price")));
                row.put("durationMinutes", num(s.get("durationMinutes")));
                out.add(row);
            }
        }
        if (out.isEmpty() && str(a.get("service")) != null) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", str(a.get("service")));
            row.put("price", num(a.get("servicePrice")));
            row.put("durationMinutes", num(a.get("durationMinutes")));
            out.add(row);
        }
        return out;
    }

    private static List<Map<String, String>> buckets(Object raw) {
        Map<String, Object> b = map(raw);
        List<Map<String, String>> out = new ArrayList<>();
        for (var e : BUCKET_TITLES.entrySet()) {
            String v = str(b.get(e.getKey()));
            if (v != null) out.add(Map.of("title", e.getValue(), "text", v));
        }
        return out;
    }

    private static Map<String, Object> color(Map<String, Object> a) {
        if (!Boolean.TRUE.equals(a.get("colorPlanned"))) return null;
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("targetLevel", num(a.get("colorTargetLevel")));
        List<Map<String, Object>> zones = new ArrayList<>();
        if (a.get("colorZones") instanceof List<?> l) {
            for (Object o : l) {
                Map<String, Object> z = map(o);
                if (str(z.get("formula")) == null && str(z.get("developer")) == null && num(z.get("minutes")) == null) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("name", str(z.get("name")));
                row.put("formula", str(z.get("formula")));
                row.put("developer", str(z.get("developer")));
                row.put("minutes", num(z.get("minutes")));
                zones.add(row);
            }
        }
        c.put("zones", zones);
        c.put("applicationOrder", str(a.get("applicationOrder")));
        return c;
    }

    private static List<Map<String, String>> menCut(Object raw) {
        Map<String, Object> d = map(raw);
        List<Map<String, String>> out = new ArrayList<>();
        Map<String, String> labels = linked("guardSides", "Sides", "guardBack", "Back", "guardTop", "Top", "fadeHeight", "Fade height",
                "fadeStart", "Fade starts", "neckline", "Neckline", "topLengthInches", "Top length (inches)", "notes", "Notes");
        for (var e : labels.entrySet()) {
            Object v = d.get(e.getKey());
            String s = v == null ? null : str(String.valueOf(v));
            if (s != null && !"null".equals(s)) out.add(Map.of("label", e.getValue(), "value", s));
        }
        return out;
    }

    /** Risks we talked through: Critical and Warning items only, in the client's words (title and what to do). */
    private static List<Map<String, String>> risks(Object raw) {
        List<Map<String, String>> out = new ArrayList<>();
        if (!(raw instanceof List<?> l)) return out;
        for (Object o : l) {
            Map<String, Object> c = map(o);
            String sev = str(c.get("severity"));
            if (!"Critical".equalsIgnoreCase(sev) && !"Warning".equalsIgnoreCase(sev)) continue;
            String title = str(c.get("title"));
            if (title == null) continue;
            Map<String, String> row = new LinkedHashMap<>();
            row.put("severity", sev);
            row.put("title", title);
            String action = str(c.get("action"));
            if (action != null) row.put("action", action);
            out.add(row);
        }
        return out;
    }

    private static String dateText(ConsultationRecord r, Salon salon, boolean withTime) {
        if (r.getSignedAt() == null) return null;
        ZoneId zone;
        try {
            zone = salon != null && salon.getTimeZone() != null ? ZoneId.of(salon.getTimeZone()) : ZoneId.systemDefault();
        } catch (DateTimeException e) {
            zone = ZoneId.systemDefault();
        }
        ZonedDateTime t = r.getSignedAt().atZone(ZoneId.systemDefault()).withZoneSameInstant(zone);
        return t.format(DateTimeFormatter.ofPattern(withTime ? "MMMM d, yyyy 'at' h:mm a z" : "MMMM d, yyyy", Locale.US));
    }

    // ------------------------------------------------------------------ small helpers

    @SuppressWarnings("unchecked")
    private Map<String, Object> read(String s) {
        if (s == null || s.isBlank()) return new HashMap<>();
        try {
            return json.readValue(s, Map.class);
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private static String str(Object o) {
        if (o == null) return null;
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : s;
    }

    private static Number num(Object o) {
        if (o instanceof Number n) return n;
        if (o == null) return null;
        try {
            return Double.valueOf(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> l) for (Object x : l) if (str(x) != null) out.add(str(x));
        return out;
    }

    private static String firstNonBlank(String... xs) {
        for (String x : xs) if (x != null && !x.isBlank()) return x;
        return null;
    }

    private static String firstName(String full) {
        if (full == null) return "there";
        return full.trim().split("\\s+")[0];
    }

    private static String stripSlash(String s) {
        if (s == null) return "";
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    static String maskEmail(String e) {
        int at = e.indexOf('@');
        if (at <= 1) return "***" + e.substring(Math.max(0, at));
        return e.charAt(0) + "***" + e.substring(at);
    }

    static String sha256(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, String> linked(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }
}
