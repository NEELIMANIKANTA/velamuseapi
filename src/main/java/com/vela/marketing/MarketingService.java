package com.vela.marketing;

import com.vela.catalog.CatalogService;
import com.vela.catalog.ServiceOffering;
import com.vela.catalog.ServiceOfferingRepository;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.features.FeatureService;
import com.vela.mail.EmailService;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.roles.Permission;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Marketing for a business: channels and keys, campaigns, automatic messages, and clients' own choices. */
@Service
@RequiredArgsConstructor
public class MarketingService {

    static final int MAX_DAYS_AHEAD = 90;

    private final CampaignRepository campaigns;
    private final RecipientRepository recipients;
    private final AutomationRepository automations;
    private final MarketingOptOutRepository optOuts;
    private final UserRepository users;
    private final SalonRepository salons;
    private final ServiceOfferingRepository services;
    private final Audiences audiences;
    private final ProviderService providers;
    private final MarketingSender sender;
    private final EmailService email;
    private final FeatureService features;
    private final CatalogService catalog;
    private final AccessRules access;

    // ------------------------------------------------------------------ who may do what

    /** The business this request is about: the admin names one; others use their own and need the permission. */
    Long scope(Long requested) {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p)) {
            if (requested == null) throw new IllegalArgumentException("Choose a business");
            salons.findById(requested).orElseThrow(() -> new IllegalArgumentException("Business not found"));
            return requested;
        }
        if (!AccessRules.can(p, Permission.MARKETING_MANAGE)) throw new AccessDeniedException("Your role doesn't include marketing");
        if (p.getSalonId() == null) throw new AccessDeniedException("Your account isn't linked to a business");
        if (requested != null && !requested.equals(p.getSalonId())) throw new AccessDeniedException("You can only run your own business's marketing");
        return p.getSalonId();
    }

    private Long writable(Long requested) {
        Long id = scope(requested);
        if (!features.marketingOn(id)) throw new IllegalArgumentException("Marketing is turned off for this business. Turn it on in Features.");
        return id;
    }

    private Salon salon(Long id) {
        return salons.findById(id).orElseThrow(() -> new IllegalArgumentException("Business not found"));
    }

    private Campaign campaign(Long salonId, Long id) {
        Campaign c = campaigns.findById(id).orElseThrow(() -> new IllegalArgumentException("Campaign not found"));
        if (!c.getSalonId().equals(salonId) || c.getAutomationId() != null) throw new IllegalArgumentException("Campaign not found");
        return c;
    }

    // ------------------------------------------------------------------ overview

    private Map<String, Object> channelStatus(Long salonId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("IN_APP", Map.of("ready", true, "source", "APP"));
        Map<String, Object> e = email.senderSummary(salonId);
        m.put("EMAIL", Map.of("ready", e.get("ready"), "source", e.get("source"), "from", Objects.toString(e.get("fromAddress"), "")));
        for (Channel c : List.of(Channel.SMS, Channel.WHATSAPP)) {
            ProviderService.Source s = providers.sourceOf(salonId, c);
            m.put(c.name(), Map.of("ready", s != ProviderService.Source.NONE, "source", s.name()));
        }
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> overview(Long requested) {
        Long id = scope(requested);
        Salon s = salon(id);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", id);
        m.put("salonName", s.getName());
        m.put("featureOn", features.marketingOn(id));
        m.put("hasAddress", s.getAddress() != null && !s.getAddress().isBlank());
        m.put("channels", channelStatus(id));
        m.put("audience", reach(id, audiences.pick(id, Campaign.Audience.ALL_CLIENTS, null, null)));
        m.put("timeZone", catalog.zoneOf(id).getId());
        return m;
    }

    private Map<String, Object> reach(Long salonId, List<User> people) {
        Map<Long, Set<String>> out = audiences.optOutsAt(salonId);
        Map<String, Object> per = new LinkedHashMap<>();
        for (Channel c : Channel.values()) {
            int n = 0;
            for (User u : people) if (Audiences.blocked(u, c, out.get(u.getUserId())) == null) n++;
            per.put(c.name(), n);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("clients", people.size());
        m.put("reach", per);
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> audiencePreview(Long requested, String audience, Integer weeks, Long serviceId) {
        Long id = scope(requested);
        Campaign.Audience a = parseAudience(audience);
        return reach(id, audiences.pick(id, a, weeks, serviceId));
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> servicesFor(Long requested) {
        Long id = scope(requested);
        List<Map<String, Object>> out = new ArrayList<>();
        for (ServiceOffering s : services.findAll()) {
            if (s.getSalonId() != null && !s.getSalonId().equals(id)) continue;
            if (!Boolean.TRUE.equals(s.getActive())) continue;
            out.add(Map.of("id", s.getId(), "name", s.getName()));
        }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("name")), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    static Campaign.Audience parseAudience(String a) {
        if (a == null || a.isBlank()) return Campaign.Audience.ALL_CLIENTS;
        try {
            return Campaign.Audience.valueOf(a.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Choose who gets it");
        }
    }

    // ------------------------------------------------------------------ campaigns

    public record CampaignInput(String name, List<String> channels, String subject, String body, String shortBody, Boolean bookButton,
                                String audience, Integer audienceWeeks, Long audienceServiceId) {
    }

    private void apply(Campaign c, CampaignInput in, Long salonId) {
        String name = in.name() == null ? "" : in.name().trim();
        if (name.isEmpty()) throw new IllegalArgumentException("Give the campaign a name");
        if (name.length() > 120) throw new IllegalArgumentException("Keep the name under 120 characters");
        EnumSet<Channel> ch = Channel.of(in.channels());
        if (ch.isEmpty()) throw new IllegalArgumentException("Choose at least one way to send it");
        validateContent(ch, in.subject(), in.body(), in.shortBody());
        Campaign.Audience a = parseAudience(in.audience());
        Integer weeks = in.audienceWeeks();
        if (weeks != null && (weeks < 1 || weeks > 260)) throw new IllegalArgumentException("Choose between 1 and 260 weeks");
        if ((a == Campaign.Audience.LAPSED || a == Campaign.Audience.RECENT || a == Campaign.Audience.NEW_CLIENTS) && weeks == null) {
            weeks = a == Campaign.Audience.LAPSED ? 8 : 4;
        }
        c.setAudienceServiceId(null);
        c.setAudienceServiceName(null);
        if (a == Campaign.Audience.SERVICE) {
            if (in.audienceServiceId() == null) throw new IllegalArgumentException("Choose the service");
            ServiceOffering s = services.findById(in.audienceServiceId()).orElseThrow(() -> new IllegalArgumentException("Service not found"));
            if (s.getSalonId() != null && !s.getSalonId().equals(salonId)) throw new IllegalArgumentException("Service not found");
            c.setAudienceServiceId(s.getId());
            c.setAudienceServiceName(s.getName());
            if (weeks == null) weeks = 52;
        }
        c.setName(name);
        c.setChannels(Channel.csv(ch));
        c.setSubject(blankToNull(in.subject()));
        c.setBody(in.body().trim());
        c.setShortBody(blankToNull(in.shortBody()));
        c.setBookButton(!Boolean.FALSE.equals(in.bookButton()));
        c.setAudience(a);
        c.setAudienceWeeks(weeks);
    }

    static void validateContent(Set<Channel> ch, String subject, String body, String shortBody) {
        if (body == null || body.isBlank()) throw new IllegalArgumentException("Write the message");
        if (body.length() > 5000) throw new IllegalArgumentException("Keep the message under 5,000 characters");
        if (ch.contains(Channel.EMAIL) && (subject == null || subject.isBlank())) throw new IllegalArgumentException("Add an email subject");
        if (subject != null && subject.length() > 160) throw new IllegalArgumentException("Keep the subject under 160 characters");
        if (shortBody != null && shortBody.length() > 320) throw new IllegalArgumentException("Keep the short text under 320 characters");
        boolean texts = ch.contains(Channel.SMS) || ch.contains(Channel.WHATSAPP);
        if (texts && (shortBody == null || shortBody.isBlank()) && body.length() > 320) {
            throw new IllegalArgumentException("Add a short text (up to 320 characters) for texts and WhatsApp");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private String myName() {
        UserPrincipal p = access.current();
        return users.findById(p.getUserId()).map(User::getFullName).orElse(p.getEmail());
    }

    @Transactional
    public Map<String, Object> create(Long requested, CampaignInput in) {
        Long id = writable(requested);
        Campaign c = Campaign.builder().salonId(id).status(Campaign.Status.DRAFT).createdBy(access.current().getUserId())
                .createdByName(myName()).build();
        apply(c, in, id);
        return json(campaigns.save(c), true);
    }

    @Transactional
    public Map<String, Object> update(Long requested, Long campaignId, CampaignInput in) {
        Long id = writable(requested);
        Campaign c = campaign(id, campaignId);
        if (c.getStatus() != Campaign.Status.DRAFT && c.getStatus() != Campaign.Status.SCHEDULED) {
            throw new IllegalArgumentException("This campaign was already sent. Make a copy to change it.");
        }
        apply(c, in, id);
        return json(campaigns.save(c), true);
    }

    @Transactional
    public Map<String, Object> copy(Long requested, Long campaignId) {
        Long id = writable(requested);
        Campaign o = campaign(id, campaignId);
        String name = (o.getName().length() > 112 ? o.getName().substring(0, 112) : o.getName()) + " (copy)";
        Campaign c = Campaign.builder().salonId(id).status(Campaign.Status.DRAFT).createdBy(access.current().getUserId())
                .createdByName(myName()).name(name)
                .channels(o.getChannels()).subject(o.getSubject()).body(o.getBody()).shortBody(o.getShortBody()).bookButton(o.getBookButton())
                .audience(o.getAudience()).audienceWeeks(o.getAudienceWeeks()).audienceServiceId(o.getAudienceServiceId())
                .audienceServiceName(o.getAudienceServiceName()).build();
        return json(campaigns.save(c), true);
    }

    @Transactional
    public Map<String, Object> delete(Long requested, Long campaignId) {
        Long id = scope(requested);
        Campaign c = campaign(id, campaignId);
        if (c.getStatus() == Campaign.Status.SENDING) throw new IllegalArgumentException("It is being sent now. Stop it first.");
        if (c.getStatus() == Campaign.Status.SENT) throw new IllegalArgumentException("Sent campaigns are kept as a record");
        recipients.deleteAll(recipients.findByCampaignIdOrderByIdAsc(c.getId(), PageRequest.of(0, 100_000)));
        campaigns.delete(c);
        return Map.of("deleted", true);
    }

    public record SendInput(String sendAt) {
    }

    /** Sends now, or at a time (the business's local time, "2026-12-20T10:00"). */
    @Transactional
    public Map<String, Object> send(Long requested, Long campaignId, SendInput in) {
        Long id = writable(requested);
        Campaign c = campaign(id, campaignId);
        if (c.getStatus() != Campaign.Status.DRAFT && c.getStatus() != Campaign.Status.SCHEDULED) {
            throw new IllegalArgumentException("This campaign was already sent");
        }
        validateContent(Channel.parse(c.getChannels()), c.getSubject(), c.getBody(), c.getShortBody());
        LocalDateTime when = LocalDateTime.now(ZoneOffset.UTC);
        if (in != null && in.sendAt() != null && !in.sendAt().isBlank()) {
            try {
                ZonedDateTime local = LocalDateTime.parse(in.sendAt().trim()).atZone(catalog.zoneOf(id));
                when = local.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("Choose the date and time");
            }
            if (when.isBefore(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1))) throw new IllegalArgumentException("Choose a time in the future");
            if (when.isAfter(LocalDateTime.now(ZoneOffset.UTC).plusDays(MAX_DAYS_AHEAD))) {
                throw new IllegalArgumentException("Schedule up to " + MAX_DAYS_AHEAD + " days ahead");
            }
        }
        c.setScheduledAt(when);
        c.setStatus(Campaign.Status.SCHEDULED);
        return json(campaigns.save(c), true);
    }

    @Transactional
    public Map<String, Object> cancel(Long requested, Long campaignId) {
        Long id = scope(requested);
        Campaign c = campaign(id, campaignId);
        if (c.getStatus() == Campaign.Status.SCHEDULED) {
            c.setStatus(Campaign.Status.DRAFT);
            c.setScheduledAt(null);
        } else if (c.getStatus() == Campaign.Status.SENDING) {
            c.setStatus(Campaign.Status.CANCELLED);
            c.setFinishedAt(LocalDateTime.now(ZoneOffset.UTC));
        } else {
            throw new IllegalArgumentException("Only a scheduled or sending campaign can be stopped");
        }
        return json(campaigns.save(c), true);
    }

    public record TestInput(List<String> channels) {
    }

    /** Sends the message to the person who is signed in, on each chosen channel, right away. */
    @Transactional(readOnly = true)
    public Map<String, Object> test(Long requested, Long campaignId, TestInput in) {
        Long id = scope(requested);
        Campaign c = campaign(id, campaignId);
        return testContent(id, MarketingSender.contentOf(c), in == null || in.channels() == null ? Channel.parse(c.getChannels())
                : Channel.of(in.channels()));
    }

    Map<String, Object> testContent(Long salonId, MarketingSender.Content content, Set<Channel> chans) {
        User me = users.findById(access.current().getUserId()).orElseThrow();
        Salon s = salon(salonId);
        Map<String, Object> results = new LinkedHashMap<>();
        for (Channel ch : chans) {
            String err;
            if ((ch == Channel.SMS || ch == Channel.WHATSAPP) && Audiences.numberOf(me) == null) err = "Add your mobile number in your profile first";
            else if (ch == Channel.EMAIL && !email.readyFor(salonId)) err = "Email isn't set up";
            else err = sender.deliver(s, me, ch, content, "test-" + MarketingSender.token(), true);
            results.put(ch.name(), err == null ? Map.of("sent", true) : Map.of("sent", false, "message", err));
        }
        return Map.of("results", results);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> list(Long requested) {
        Long id = scope(requested);
        return campaigns.findBySalonIdAndAutomationIdIsNullOrderByCreatedAtDesc(id).stream().map(c -> json(c, false)).toList();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> get(Long requested, Long campaignId) {
        Long id = scope(requested);
        return json(campaign(id, campaignId), true);
    }

    /** Who a campaign (or an automatic message, by its kind) went to. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> recipientList(Long requested, Long campaignId, String status) {
        Long id = scope(requested);
        Campaign c = campaigns.findById(campaignId).orElseThrow(() -> new IllegalArgumentException("Campaign not found"));
        if (!c.getSalonId().equals(id)) throw new IllegalArgumentException("Campaign not found");
        return recipientRows(c, status);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> automationRecipients(Long requested, String kind, String status) {
        Long id = scope(requested);
        Automation.Kind k = kindOf(kind);
        return automations.findBySalonIdAndKind(id, k).flatMap(a -> campaigns.findFirstByAutomationId(a.getId()))
                .map(c -> recipientRows(c, status)).orElse(List.of());
    }

    private List<Map<String, Object>> recipientRows(Campaign c, String status) {
        List<Recipient> rows = recipients.findByCampaignIdOrderByIdAsc(c.getId(), PageRequest.of(0, 2000));
        Map<Long, User> people = new HashMap<>();
        users.findAllById(rows.stream().map(Recipient::getUserId).distinct().toList()).forEach(u -> people.put(u.getUserId(), u));
        ZoneId zone = catalog.zoneOf(c.getSalonId());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Recipient r : rows) {
            if (status != null && !status.isBlank() && !r.getStatus().name().equalsIgnoreCase(status)) continue;
            User u = people.get(r.getUserId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.getId());
            m.put("clientName", u == null ? "Removed" : u.getFullName());
            m.put("channel", r.getChannel());
            m.put("status", r.getStatus());
            m.put("reason", r.getReason());
            m.put("sentAt", local(r.getSentAt(), zone));
            m.put("opened", r.getOpenedAt() != null);
            out.add(m);
        }
        return out;
    }

    Map<String, Object> stats(Long campaignId) {
        Map<String, Map<String, Long>> by = new LinkedHashMap<>();
        long queued = 0, sent = 0, failed = 0, skipped = 0, opened = 0;
        for (Object[] row : recipients.stats(campaignId)) {
            String ch = (String) row[0];
            Recipient.Status st = (Recipient.Status) row[1];
            long n = ((Number) row[2]).longValue(), o = ((Number) row[3]).longValue();
            Map<String, Long> m = by.computeIfAbsent(ch, k -> {
                Map<String, Long> x = new LinkedHashMap<>();
                for (String key : List.of("queued", "sent", "failed", "skipped", "opened")) x.put(key, 0L);
                return x;
            });
            m.merge(st.name().toLowerCase(Locale.ROOT), n, Long::sum);
            m.merge("opened", o, Long::sum);
            switch (st) {
                case QUEUED -> queued += n;
                case SENT -> sent += n;
                case FAILED -> failed += n;
                case SKIPPED -> skipped += n;
            }
            opened += o;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("queued", queued);
        m.put("sent", sent);
        m.put("failed", failed);
        m.put("skipped", skipped);
        m.put("opened", opened);
        m.put("byChannel", by);
        return m;
    }

    Map<String, Object> json(Campaign c, boolean full) {
        ZoneId zone = catalog.zoneOf(c.getSalonId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("name", c.getName());
        m.put("channels", Channel.parse(c.getChannels()).stream().map(Enum::name).toList());
        m.put("status", c.getStatus());
        m.put("audience", c.getAudience());
        m.put("audienceWeeks", c.getAudienceWeeks());
        m.put("audienceServiceId", c.getAudienceServiceId());
        m.put("audienceServiceName", c.getAudienceServiceName());
        m.put("scheduledAt", local(c.getScheduledAt(), zone));
        m.put("startedAt", local(c.getStartedAt(), zone));
        m.put("finishedAt", local(c.getFinishedAt(), zone));
        m.put("createdByName", c.getCreatedByName());
        m.put("createdAt", c.getCreatedAt());
        m.put("stats", stats(c.getId()));
        if (full) {
            m.put("subject", c.getSubject());
            m.put("body", c.getBody());
            m.put("shortBody", c.getShortBody());
            m.put("bookButton", Boolean.TRUE.equals(c.getBookButton()));
        }
        return m;
    }

    /** A UTC time as the business's local time ("2026-12-20T10:00"). */
    static String local(LocalDateTime utc, ZoneId zone) {
        if (utc == null) return null;
        return utc.atZone(ZoneOffset.UTC).withZoneSameInstant(zone).toLocalDateTime().withSecond(0).withNano(0).toString();
    }

    // ------------------------------------------------------------------ automatic messages

    static String automationName(Automation.Kind k) {
        return switch (k) {
            case WE_MISS_YOU -> "We miss you";
            case BIRTHDAY -> "Happy birthday";
            case WELCOME -> "Welcome after the first visit";
        };
    }

    static Automation.Kind kindOf(String kind) {
        try {
            return Automation.Kind.valueOf(kind.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Unknown automatic message");
        }
    }

    static Automation defaults(Long salonId, Automation.Kind k) {
        Automation a = Automation.builder().salonId(salonId).kind(k).enabled(false).channels("EMAIL,IN_APP").bookButton(true)
                .waitValue(MarketingSender.defaultWait(k)).build();
        switch (k) {
            case WE_MISS_YOU -> {
                a.setSubject("We miss you, {{firstName}}");
                a.setBody("Hi {{firstName}},\n\nIt has been a while since your last visit to {{businessName}}. We would love to see you again. Book a time that suits you.");
                a.setShortBody("We miss you, {{firstName}}! Book your next visit: {{bookLink}}");
            }
            case BIRTHDAY -> {
                a.setSubject("Happy birthday, {{firstName}}!");
                a.setBody("Hi {{firstName}},\n\nHappy birthday from all of us at {{businessName}}! Treat yourself to some time with us this month.");
                a.setShortBody("Happy birthday, {{firstName}}! From all of us at {{businessName}}.");
            }
            case WELCOME -> {
                a.setSubject("Thank you for visiting {{businessName}}");
                a.setBody("Hi {{firstName}},\n\nThank you for your first visit to {{businessName}}. We hope you loved it. When you are ready, book your next visit here.");
                a.setShortBody("Thanks for visiting {{businessName}}, {{firstName}}! Book again: {{bookLink}}");
            }
        }
        return a;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> automationList(Long requested) {
        Long id = scope(requested);
        Map<Automation.Kind, Automation> saved = new EnumMap<>(Automation.Kind.class);
        for (Automation a : automations.findBySalonId(id)) saved.put(a.getKind(), a);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Automation.Kind k : Automation.Kind.values()) out.add(automationJson(saved.getOrDefault(k, defaults(id, k))));
        return out;
    }

    Map<String, Object> automationJson(Automation a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", a.getKind());
        m.put("name", automationName(a.getKind()));
        m.put("enabled", Boolean.TRUE.equals(a.getEnabled()));
        m.put("channels", Channel.parse(a.getChannels()).stream().map(Enum::name).toList());
        m.put("subject", a.getSubject());
        m.put("body", a.getBody());
        m.put("shortBody", a.getShortBody());
        m.put("bookButton", Boolean.TRUE.equals(a.getBookButton()));
        m.put("waitValue", a.getWaitValue());
        m.put("updatedAt", a.getUpdatedAt());
        m.put("updatedBy", a.getUpdatedBy());
        m.put("stats", a.getId() == null ? null : campaigns.findFirstByAutomationId(a.getId()).map(c -> stats(c.getId())).orElse(null));
        return m;
    }

    public record AutomationInput(Boolean enabled, List<String> channels, String subject, String body, String shortBody,
                                  Boolean bookButton, Integer waitValue) {
    }

    @Transactional
    public Map<String, Object> saveAutomation(Long requested, String kind, AutomationInput in) {
        Long id = writable(requested);
        Automation.Kind k = kindOf(kind);
        Automation a = automations.findBySalonIdAndKind(id, k).orElseGet(() -> defaults(id, k));
        if (in.channels() != null) {
            EnumSet<Channel> ch = Channel.of(in.channels());
            if (ch.isEmpty()) throw new IllegalArgumentException("Choose at least one way to send it");
            a.setChannels(Channel.csv(ch));
        }
        if (in.subject() != null) a.setSubject(blankToNull(in.subject()));
        if (in.body() != null) a.setBody(in.body().trim());
        if (in.shortBody() != null) a.setShortBody(blankToNull(in.shortBody()));
        if (in.bookButton() != null) a.setBookButton(in.bookButton());
        if (in.waitValue() != null && k != Automation.Kind.BIRTHDAY) {
            int max = k == Automation.Kind.WE_MISS_YOU ? 104 : 60;
            if (in.waitValue() < 1 || in.waitValue() > max) throw new IllegalArgumentException("Choose between 1 and " + max);
            a.setWaitValue(in.waitValue());
        }
        validateContent(Channel.parse(a.getChannels()), a.getSubject(), a.getBody(), a.getShortBody());
        if (in.enabled() != null) a.setEnabled(in.enabled());
        a.setUpdatedBy(access.current().getEmail());
        automations.save(a);
        return automationJson(a);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> testAutomation(Long requested, String kind, TestInput in) {
        Long id = scope(requested);
        Automation.Kind k = kindOf(kind);
        Automation a = automations.findBySalonIdAndKind(id, k).orElseGet(() -> defaults(id, k));
        MarketingSender.Content content = new MarketingSender.Content(a.getSubject(), a.getBody(), a.getShortBody(),
                Boolean.TRUE.equals(a.getBookButton()), automationName(k));
        return testContent(id, content, in == null || in.channels() == null ? Channel.parse(a.getChannels()) : Channel.of(in.channels()));
    }

    // ------------------------------------------------------------------ channels and keys

    @Transactional(readOnly = true)
    public Map<String, Object> channels(Long requested) {
        Long id = scope(requested);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", id);
        Map<String, Object> e = new LinkedHashMap<>(email.studioView(id));
        e.put("inUse", email.senderSummary(id).get("source"));
        m.put("email", e);
        m.put("sms", providers.view(id, Channel.SMS));
        m.put("whatsapp", providers.view(id, Channel.WHATSAPP));
        return m;
    }

    @Transactional
    public Map<String, Object> saveEmail(Long requested, EmailService.SettingsInput in) {
        Long id = scope(requested);
        if (!AccessRules.isAdmin(access.current()) && in.host() != null && !in.host().isBlank()) providers.checkHost(in.host().trim());
        email.updateStudio(id, in);
        return channels(id);
    }

    @Transactional
    public Map<String, Object> removeEmail(Long requested) {
        Long id = scope(requested);
        email.removeStudio(id);
        return channels(id);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> testEmail(Long requested, String to) {
        return email.sendStudioTest(scope(requested), to);
    }

    @Transactional
    public Map<String, Object> saveProvider(Long requested, Channel c, ProviderService.Input in) {
        Long id = scope(requested);
        providers.save(id, c, in);
        return channels(id);
    }

    @Transactional
    public Map<String, Object> removeProvider(Long requested, Channel c) {
        Long id = scope(requested);
        providers.remove(id, c);
        return channels(id);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> testProvider(Long requested, Channel c, String to) {
        Long id = scope(requested);
        return providers.test(id, c, to, salon(id).getName());
    }

    // ------------------------------------------------------------------ clients' own choices

    /** Every business that may send me offers, and what I allow from each. */
    @Transactional(readOnly = true)
    public Map<String, Object> myChoices(Long userId) {
        User u = users.findById(userId).orElseThrow();
        Map<Long, Set<String>> out = new HashMap<>();
        for (MarketingOptOut o : optOuts.findByUserId(userId)) out.computeIfAbsent(o.getSalonId(), k -> new HashSet<>()).add(o.getChannel());
        Set<Long> ids = new LinkedHashSet<>(audiences.clientSalons(userId));
        ids.addAll(out.keySet());
        List<Map<String, Object>> list = new ArrayList<>();
        for (Salon s : salons.findAllById(ids)) {
            Set<String> off = out.getOrDefault(s.getSalonId(), Set.of());
            Map<String, Object> allowed = new LinkedHashMap<>();
            for (Channel c : Channel.values()) allowed.put(c.name(), !off.contains(c.name()));
            list.add(Map.of("salonId", s.getSalonId(), "salonName", s.getName(), "allowed", allowed));
        }
        list.sort(Comparator.comparing(m -> String.valueOf(m.get("salonName")), String.CASE_INSENSITIVE_ORDER));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("businesses", list);
        m.put("emailOffers", u.wantsEmailOffers());
        m.put("smsOffers", u.wantsSmsOffers());
        m.put("whatsappOffers", u.wantsWhatsappOffers());
        m.put("birthday", u.getBirthdayMd());
        return m;
    }

    public record ChoiceInput(String channel, Boolean allowed) {
    }

    @Transactional
    public Map<String, Object> setChoice(Long userId, Long salonId, ChoiceInput in) {
        salon(salonId);
        Channel c;
        try {
            c = Channel.valueOf(in.channel().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Choose app, email, text or WhatsApp");
        }
        setOptOut(userId, salonId, c, !Boolean.TRUE.equals(in.allowed()), "SETTINGS");
        return myChoices(userId);
    }

    void setOptOut(Long userId, Long salonId, Channel c, boolean out, String source) {
        Optional<MarketingOptOut> row = optOuts.findByUserIdAndSalonIdAndChannel(userId, salonId, c.name());
        if (out && row.isEmpty()) {
            optOuts.save(MarketingOptOut.builder().userId(userId).salonId(salonId).channel(c.name()).source(source).build());
        } else if (!out) {
            row.ifPresent(optOuts::delete);
        }
    }

    // ------------------------------------------------------------------ unsubscribe links (no sign-in)

    private Recipient byToken(String token) {
        if (token == null || token.length() > 40) throw new IllegalArgumentException("This link isn't valid");
        return recipients.findByToken(token).orElseThrow(() -> new IllegalArgumentException("This link isn't valid"));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> unsubscribeInfo(String token) {
        Recipient r = byToken(token);
        Set<String> off = audiences.optOutsOf(r.getUserId(), r.getSalonId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("businessName", salons.findById(r.getSalonId()).map(Salon::getName).orElse("this business"));
        m.put("channel", r.getChannel());
        m.put("unsubscribed", off.contains(r.getChannel()));
        m.put("unsubscribedAll", Arrays.stream(Channel.values()).allMatch(c -> off.contains(c.name())));
        return m;
    }

    public record UnsubscribeInput(Boolean all, Boolean undo) {
    }

    @Transactional
    public Map<String, Object> unsubscribe(String token, UnsubscribeInput in, String source) {
        Recipient r = byToken(token);
        boolean undo = in != null && Boolean.TRUE.equals(in.undo());
        boolean all = in != null && Boolean.TRUE.equals(in.all());
        for (Channel c : all ? EnumSet.allOf(Channel.class) : EnumSet.of(Channel.valueOf(r.getChannel()))) {
            setOptOut(r.getUserId(), r.getSalonId(), c, !undo, source);
        }
        return unsubscribeInfo(token);
    }

    @Transactional
    public void opened(String token) {
        if (token == null || token.length() > 40) return;
        recipients.findByToken(token).ifPresent(r -> {
            if (r.getOpenedAt() == null && "EMAIL".equals(r.getChannel())) {
                r.setOpenedAt(LocalDateTime.now(ZoneOffset.UTC));
                recipients.save(r);
            }
        });
    }
}
