package com.vela.marketing;

import com.vela.billing.BillingService;
import com.vela.catalog.CatalogService;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.features.FeatureService;
import com.vela.mail.EmailService;
import com.vela.notify.Notifier;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sends marketing: starts scheduled campaigns, delivers queued messages one by one (texts and WhatsApp only in
 * the daytime, salon time), and runs the automatic messages. Runs on one server instance.
 */
@Slf4j
@Component
public class MarketingSender {

    private static final Pattern VAR = Pattern.compile("\\{\\{\\s*([a-zA-Z]+)\\s*}}");
    private static final SecureRandom RANDOM = new SecureRandom();
    static final String TEXT_STOP = " Reply STOP to opt out.";

    private final CampaignRepository campaigns;
    private final RecipientRepository recipients;
    private final AutomationRepository automations;
    private final AutomationLogRepository autoLog;
    private final UserRepository users;
    private final SalonRepository salons;
    private final Audiences audiences;
    private final ProviderService providers;
    private final EmailService email;
    private final Notifier notifier;
    private final FeatureService features;
    private final CatalogService catalog;
    private final BillingService billing;

    @Value("${vela.marketing.enabled:true}")
    private boolean enabled;
    @Value("${vela.marketing.batch:200}")
    private int batch;
    @Value("${vela.marketing.text-from-hour:9}")
    private int textFrom;
    @Value("${vela.marketing.text-to-hour:20}")
    private int textTo;
    @Value("${vela.marketing.auto-from-hour:10}")
    private int autoFrom;
    @Value("${vela.marketing.auto-to-hour:18}")
    private int autoTo;

    public MarketingSender(CampaignRepository campaigns, RecipientRepository recipients, AutomationRepository automations,
                           AutomationLogRepository autoLog, UserRepository users, SalonRepository salons, Audiences audiences,
                           ProviderService providers, EmailService email, Notifier notifier, FeatureService features,
                           CatalogService catalog, BillingService billing) {
        this.campaigns = campaigns;
        this.recipients = recipients;
        this.automations = automations;
        this.autoLog = autoLog;
        this.users = users;
        this.salons = salons;
        this.audiences = audiences;
        this.providers = providers;
        this.email = email;
        this.notifier = notifier;
        this.features = features;
        this.catalog = catalog;
        this.billing = billing;
    }

    // ------------------------------------------------------------------ content

    /** What one client receives. */
    record Content(String subject, String body, String shortBody, boolean bookButton, String title) {
    }

    static Content contentOf(Campaign c) {
        return new Content(c.getSubject(), c.getBody(), c.getShortBody(), Boolean.TRUE.equals(c.getBookButton()), c.getName());
    }

    String web() {
        String w = billing.webAddress();
        return w.endsWith("/") ? w.substring(0, w.length() - 1) : w;
    }

    Map<String, String> vars(User u, Salon s) {
        Map<String, String> m = new HashMap<>();
        String full = u.getFullName() == null ? "" : u.getFullName().trim();
        m.put("firstName", full.isEmpty() ? "there" : full.split("\\s+")[0]);
        m.put("businessName", s.getName());
        m.put("bookLink", web() + "/app/book?salonId=" + s.getSalonId());
        return m;
    }

    static String fill(String template, Map<String, String> vars) {
        if (template == null) return "";
        Matcher m = VAR.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(vars.getOrDefault(m.group(1), "")));
        m.appendTail(out);
        return out.toString();
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    static String shortText(Content c, Map<String, String> vars) {
        String t = c.shortBody() != null && !c.shortBody().isBlank() ? c.shortBody() : c.body();
        return fill(t, vars).trim();
    }

    String emailHtml(Salon s, Content c, Map<String, String> vars, String token, boolean test) {
        String body = esc(fill(c.body(), vars).trim()).replace("\r\n", "\n").replace("\n\n", "</p><p style=\"margin:0 0 14px\">")
                .replace("\n", "<br>");
        String unsub = web() + "/u/" + token;
        StringBuilder h = new StringBuilder();
        h.append("<!DOCTYPE html><html><body style=\"margin:0;background:#f6f1ea;font-family:Georgia,'Times New Roman',serif;color:#2b2320\">")
                .append("<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\"><tr><td align=\"center\" style=\"padding:24px 12px\">")
                .append("<table role=\"presentation\" width=\"100%\" style=\"max-width:560px;background:#ffffff;border-radius:12px\" cellpadding=\"0\" cellspacing=\"0\">")
                .append("<tr><td style=\"padding:22px 28px;border-bottom:1px solid #eadfce;font-size:20px;letter-spacing:.5px\">")
                .append(esc(s.getName())).append("</td></tr>")
                .append("<tr><td style=\"padding:24px 28px;font-family:Arial,Helvetica,sans-serif;font-size:15px;line-height:1.6\"><p style=\"margin:0 0 14px\">")
                .append(body).append("</p>");
        if (c.bookButton()) {
            h.append("<p style=\"margin:22px 0 4px\"><a href=\"").append(esc(vars.get("bookLink")))
                    .append("\" style=\"background:#2b2320;color:#ffffff;text-decoration:none;padding:12px 22px;border-radius:24px;display:inline-block\">Book a visit</a></p>");
        }
        h.append("</td></tr><tr><td style=\"padding:16px 28px 22px;font-family:Arial,Helvetica,sans-serif;font-size:12px;color:#857a70;border-top:1px solid #eadfce\">")
                .append("You get this because you are a client of ").append(esc(s.getName())).append(".");
        if (s.getAddress() != null && !s.getAddress().isBlank()) h.append("<br>").append(esc(s.getAddress()));
        h.append("<br><a href=\"").append(esc(unsub)).append("\" style=\"color:#857a70\">Unsubscribe</a>")
                .append("</td></tr></table></td></tr></table>");
        if (!test) h.append("<img src=\"").append(esc(web() + "/api/v1/public/marketing/o/" + token + ".gif"))
                .append("\" width=\"1\" height=\"1\" alt=\"\" style=\"display:block\">");
        h.append("</body></html>");
        return h.toString();
    }

    String emailText(Salon s, Content c, Map<String, String> vars, String token) {
        StringBuilder t = new StringBuilder(fill(c.body(), vars).trim());
        if (c.bookButton()) t.append("\n\nBook a visit: ").append(vars.get("bookLink"));
        t.append("\n\n--\nYou get this because you are a client of ").append(s.getName()).append('.');
        if (s.getAddress() != null && !s.getAddress().isBlank()) t.append('\n').append(s.getAddress());
        t.append("\nUnsubscribe: ").append(web()).append("/u/").append(token);
        return t.toString();
    }

    /** Delivers one message. Returns null when sent, otherwise the reason. */
    String deliver(Salon s, User u, Channel ch, Content c, String token, boolean test) {
        Map<String, String> vars = vars(u, s);
        switch (ch) {
            case IN_APP -> {
                String title = c.subject() != null && !c.subject().isBlank() ? fill(c.subject(), vars) : s.getName();
                notifier.inbox(u.getUserId(), "OFFER", s.getName() + ": " + title, shortText(c, vars), "book");
                return null;
            }
            case EMAIL -> {
                String subject = fill(c.subject() == null || c.subject().isBlank() ? c.title() : c.subject(), vars);
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("List-Unsubscribe", "<" + web() + "/api/v1/public/marketing/u/" + token + "/one-click>");
                headers.put("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
                return email.sendNow(s.getSalonId(), u.getEmail(), (test ? "[Test] " : "") + subject, emailHtml(s, c, vars, token, test),
                        emailText(s, c, vars, token), headers, s.getName());
            }
            case SMS -> {
                ProviderService.Resolved r = providers.resolve(s.getSalonId(), Channel.SMS);
                return providers.send(r, ch, Audiences.numberOf(u), s.getName() + ": " + shortText(c, vars) + TEXT_STOP, vars);
            }
            case WHATSAPP -> {
                ProviderService.Resolved r = providers.resolve(s.getSalonId(), Channel.WHATSAPP);
                return providers.send(r, ch, Audiences.numberOf(u), shortText(c, vars), vars);
            }
        }
        return "Unknown channel";
    }

    static String token() {
        byte[] b = new byte[18];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    // ------------------------------------------------------------------ queueing

    /** Adds one row per client and channel: queued, or skipped with the reason. Returns how many were queued. */
    int enqueue(Campaign c, List<User> people) {
        EnumSet<Channel> chans = Channel.parse(c.getChannels());
        Map<Long, Set<String>> out = audiences.optOutsAt(c.getSalonId());
        List<Recipient> rows = new ArrayList<>();
        int queued = 0;
        for (User u : people) {
            for (Channel ch : chans) {
                String why = Audiences.blocked(u, ch, out.get(u.getUserId()));
                if (why == null && (ch == Channel.SMS || ch == Channel.WHATSAPP) && providers.resolve(c.getSalonId(), ch) == null) {
                    why = ch == Channel.SMS ? "Texting isn't set up" : "WhatsApp isn't set up";
                }
                if (why == null && ch == Channel.EMAIL && !email.readyFor(c.getSalonId())) why = "Email isn't set up";
                rows.add(Recipient.builder().campaignId(c.getId()).salonId(c.getSalonId()).userId(u.getUserId()).channel(ch.name())
                        .status(why == null ? Recipient.Status.QUEUED : Recipient.Status.SKIPPED).reason(why).token(token()).build());
                if (why == null) queued++;
            }
        }
        recipients.saveAll(rows);
        return queued;
    }

    // ------------------------------------------------------------------ jobs

    @Scheduled(initialDelayString = "${vela.marketing.initial-delay-ms:45000}", fixedDelayString = "${vela.marketing.every-ms:30000}")
    public void tick() {
        if (!enabled) return;
        try {
            startDue();
            deliverQueued();
            finishDone();
        } catch (RuntimeException e) {
            log.warn("Marketing run failed: {}", e.getMessage());
        }
    }

    void startDue() {
        for (Campaign c : campaigns.findByStatusAndScheduledAtLessThanEqual(Campaign.Status.SCHEDULED, LocalDateTime.now(ZoneOffset.UTC))) {
            c.setStatus(Campaign.Status.SENDING);
            c.setStartedAt(LocalDateTime.now(ZoneOffset.UTC));
            campaigns.save(c);
            if (!features.marketingOn(c.getSalonId())) {
                c.setStatus(Campaign.Status.CANCELLED);
                campaigns.save(c);
                log.info("Campaign {} not sent: marketing is off for business {}", c.getId(), c.getSalonId());
                continue;
            }
            int n = enqueue(c, audiences.pick(c.getSalonId(), c.getAudience(), c.getAudienceWeeks(), c.getAudienceServiceId()));
            log.info("Campaign {} started: {} messages queued", c.getId(), n);
        }
    }

    void deliverQueued() {
        List<Recipient> due = recipients.findByStatusOrderByIdAsc(Recipient.Status.QUEUED, PageRequest.of(0, Math.max(1, batch)));
        if (due.isEmpty()) return;
        Map<Long, Optional<Campaign>> cs = new HashMap<>();
        Map<Long, Optional<Salon>> ss = new HashMap<>();
        Map<Long, Set<String>> optCache = new HashMap<>();
        int sent = 0, failed = 0;
        for (Recipient r : due) {
            Campaign c = cs.computeIfAbsent(r.getCampaignId(), campaigns::findById).orElse(null);
            Salon s = ss.computeIfAbsent(r.getSalonId(), salons::findById).orElse(null);
            if (c == null || s == null || c.getStatus() == Campaign.Status.CANCELLED) {
                mark(r, Recipient.Status.SKIPPED, c == null || s == null ? "Campaign removed" : "Campaign cancelled");
                continue;
            }
            Channel ch = Channel.valueOf(r.getChannel());
            if ((ch == Channel.SMS || ch == Channel.WHATSAPP) && !daytime(r.getSalonId(), textFrom, textTo)) continue;
            User u = users.findById(r.getUserId()).orElse(null);
            String why = u == null || !Audiences.client(u, r.getSalonId()) ? "No longer a client"
                    : Audiences.blocked(u, ch, optCache.computeIfAbsent(r.getUserId() * 31 + r.getSalonId(),
                    k -> audiences.optOutsOf(r.getUserId(), r.getSalonId())));
            if (why != null) {
                mark(r, Recipient.Status.SKIPPED, why);
                continue;
            }
            String err;
            try {
                err = deliver(s, u, ch, contentOf(c), r.getToken(), false);
            } catch (RuntimeException e) {
                err = "Error: " + e.getClass().getSimpleName();
            }
            if (err == null) {
                r.setSentAt(LocalDateTime.now(ZoneOffset.UTC));
                mark(r, Recipient.Status.SENT, null);
                sent++;
            } else {
                mark(r, Recipient.Status.FAILED, err);
                failed++;
            }
        }
        if (sent + failed > 0) log.info("Marketing messages: {} sent, {} failed", sent, failed);
    }

    private void mark(Recipient r, Recipient.Status st, String reason) {
        r.setStatus(st);
        r.setReason(reason == null ? null : reason.length() > 200 ? reason.substring(0, 200) : reason);
        recipients.save(r);
    }

    void finishDone() {
        for (Campaign c : campaigns.findByStatus(Campaign.Status.SENDING)) {
            if (recipients.countByCampaignIdAndStatus(c.getId(), Recipient.Status.QUEUED) == 0) {
                c.setStatus(Campaign.Status.SENT);
                c.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));
                campaigns.save(c);
            }
        }
    }

    boolean daytime(Long salonId, int from, int to) {
        int h = ZonedDateTime.now(catalog.zoneOf(salonId)).getHour();
        return h >= from && h < to;
    }

    // ------------------------------------------------------------------ automatic messages

    @Scheduled(initialDelayString = "${vela.marketing.initial-delay-ms:45000}", fixedDelayString = "${vela.marketing.auto-every-ms:3600000}")
    public void runAutomations() {
        if (!enabled) return;
        for (Automation a : automations.findByEnabledTrue()) {
            try {
                runOne(a);
            } catch (RuntimeException e) {
                log.warn("Automatic message {} failed: {}", a.getId(), e.getMessage());
            }
        }
    }

    /** The campaign row an automatic message keeps its sends and numbers in. */
    Campaign backing(Automation a) {
        Campaign c = campaigns.findFirstByAutomationId(a.getId()).orElseGet(() -> Campaign.builder()
                .salonId(a.getSalonId()).automationId(a.getId()).status(Campaign.Status.AUTOMATIC).build());
        c.setName(MarketingService.automationName(a.getKind()));
        c.setChannels(a.getChannels());
        c.setSubject(a.getSubject());
        c.setBody(a.getBody());
        c.setShortBody(a.getShortBody());
        c.setBookButton(a.getBookButton());
        return campaigns.save(c);
    }

    void runOne(Automation a) {
        if (!features.marketingOn(a.getSalonId()) || !daytime(a.getSalonId(), autoFrom, autoTo)) return;
        LocalDate today = audiences.today(a.getSalonId());
        Map<Long, String> occasions = new LinkedHashMap<>();
        int wait = a.getWaitValue() == null ? defaultWait(a.getKind()) : a.getWaitValue();
        switch (a.getKind()) {
            case WE_MISS_YOU -> {
                LocalDate cutoff = today.minusWeeks(wait);
                Set<Long> upcoming = new HashSet<>(audiences.bookingsUpcoming(a.getSalonId(), today));
                audiences.spans(a.getSalonId()).forEach((id, s) -> {
                    // lapsed, but not years ago: only the last 8 weeks past the cutoff
                    if (s.last().isBefore(cutoff) && !s.last().isBefore(cutoff.minusWeeks(8)) && !upcoming.contains(id)) {
                        occasions.put(id, s.last().toString());
                    }
                });
            }
            case BIRTHDAY -> {
                String md = String.format("%02d-%02d", today.getMonthValue(), today.getDayOfMonth());
                boolean feb28NoLeap = md.equals("02-28") && !today.isLeapYear();
                for (User u : users.findAllById(audiences.clientIds(a.getSalonId()))) {
                    String b = u.getBirthdayMd();
                    if (b != null && (b.equals(md) || feb28NoLeap && b.equals("02-29"))) occasions.put(u.getUserId(), String.valueOf(today.getYear()));
                }
            }
            case WELCOME -> audiences.spans(a.getSalonId()).forEach((id, s) -> {
                if (!s.first().isAfter(today.minusDays(wait)) && s.first().isAfter(today.minusDays(wait + 7L))) occasions.put(id, "once");
            });
        }
        if (occasions.isEmpty()) return;
        List<User> people = new ArrayList<>();
        Map<Long, String> fresh = new LinkedHashMap<>();
        for (User u : users.findAllById(occasions.keySet())) {
            String occ = occasions.get(u.getUserId());
            if (!Audiences.client(u, a.getSalonId()) || autoLog.existsByAutomationIdAndUserIdAndOccasion(a.getId(), u.getUserId(), occ)) continue;
            people.add(u);
            fresh.put(u.getUserId(), occ);
        }
        if (people.isEmpty()) return;
        Campaign c = backing(a);
        enqueue(c, people);
        fresh.forEach((id, occ) -> autoLog.save(AutomationLog.builder().automationId(a.getId()).userId(id).occasion(occ).build()));
        log.info("Automatic message {} ({}) queued for {} client(s)", a.getId(), a.getKind(), people.size());
    }

    static int defaultWait(Automation.Kind k) {
        return switch (k) {
            case WE_MISS_YOU -> 8;
            case WELCOME -> 1;
            case BIRTHDAY -> 0;
        };
    }
}
