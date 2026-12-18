package com.vela.billing;

import com.vela.billing.StripeClient.StripeException;
import com.vela.billing.SubscriptionPlan.Audience;
import com.vela.entity.Role;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Subscriptions for the consultation and education software, set up entirely by the admin:
 * the platform Stripe account, the plans (price, interval, trial, seats, features) and the
 * "subscriptions required" switch. Stylists buy INDIVIDUAL plans; a school or salon buys a SCHOOL
 * plan that covers its instructors and students. Clients and admins never need a plan.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BillingService {

    /** What a plan can include (code -> label shown to people). */
    public static final Map<String, String> FEATURES = Collections.unmodifiableMap(new LinkedHashMap<>() {{
        put("CONSULTATIONS", "Run consultations");
        put("AI_ANALYSIS", "AI analysis");
        put("RECORDS", "Consultation records");
        put("SUPERVISION", "Supervised student consultations");
        put("ACADEMY", "Academy lessons and practice");
        put("MARKETPLACE", "Marketplace courses");
    }});

    private static final Set<Subscription.Status> LIVE = EnumSet.of(
            Subscription.Status.TRIALING, Subscription.Status.ACTIVE, Subscription.Status.MANUAL);

    private final PaymentSettingsRepository settingsRepo;
    private final StudioPaymentSettingsRepository studioRepo;
    private final SubscriptionPlanRepository plans;
    private final SubscriptionRepository subs;
    private final SalonRepository salons;
    private final UserRepository users;
    private final AccessRules access;
    private final SecretBox box;
    private final StripeClient stripe;
    private final org.springframework.beans.factory.ObjectProvider<com.vela.home.PackagePurchaseService> packagePurchases;
    private final org.springframework.beans.factory.ObjectProvider<com.vela.market.MarketPayments> marketPayments;

    @Value("${vela.app.web-url:${VELA_WEB_APP_URL:http://127.0.0.1:4180}}")
    private String webUrl;

    @Value("${vela.server.public-url:${VELA_PUBLIC_URL:}}")
    private String publicUrl;

    // ------------------------------------------------------------------ platform settings

    PaymentSettings settings() {
        return settingsRepo.findById(PaymentSettings.SINGLETON_ID).orElseGet(() -> PaymentSettings.builder()
                .id(PaymentSettings.SINGLETON_ID).subscriptionsRequired(false).graceDays(3).currency("usd").build());
    }

    String platformKey() {
        return box.decrypt(settings().getSecretKey());
    }

    /** A studio's own Stripe secret key ("" when it has none). */
    String studioKey(Long salonId) {
        return salonId == null ? "" : studioRepo.findById(salonId).map(x -> box.decrypt(x.getSecretKey())).orElse("");
    }

    /** The Stripe account a plan is billed in: the studio's for a studio membership, otherwise the platform's. */
    String keyFor(SubscriptionPlan p) {
        return p.getSalonId() != null ? studioKey(p.getSalonId()) : platformKey();
    }

    String keyForAccount(Long accountSalonId) {
        return accountSalonId != null ? studioKey(accountSalonId) : platformKey();
    }

    String web() {
        return webUrl.endsWith("/") ? webUrl.substring(0, webUrl.length() - 1) : webUrl;
    }

    // ------------------------------------------------------------------ for other parts of the app (packages)

    /** Stripe secret key of the account that sells something: a studio's own, or the platform's when salonId is null. */
    public String sellerKey(Long salonId) {
        return keyForAccount(salonId);
    }

    /** The web app's address (for payment return pages). */
    public String webAddress() {
        return web();
    }

    /** The platform currency ("usd" by default). */
    public String currency() {
        String c = settings().getCurrency();
        return c == null || c.isBlank() ? "usd" : c;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> settingsView() {
        PaymentSettings s = settings();
        String secret = box.decrypt(s.getSecretKey());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("publishableKey", s.getPublishableKey());
        m.put("hasSecretKey", !secret.isEmpty());
        m.put("secretKeyHint", SecretBox.hint(secret));
        String wh = box.decrypt(s.getWebhookSecret());
        m.put("hasWebhookSecret", !wh.isEmpty());
        m.put("webhookSecretHint", SecretBox.hint(wh));
        m.put("mode", StripeClient.mode(secret));
        m.put("subscriptionsRequired", Boolean.TRUE.equals(s.getSubscriptionsRequired()));
        m.put("graceDays", s.getGraceDays() == null ? 3 : s.getGraceDays());
        m.put("currency", s.getCurrency() == null ? "usd" : s.getCurrency());
        m.put("webhookUrl", webhookUrl("/api/v1/public/stripe/platform"));
        m.put("webhookEvents", List.of("checkout.session.completed", "customer.subscription.created",
                "customer.subscription.updated", "customer.subscription.deleted", "invoice.paid", "invoice.payment_failed"));
        m.put("features", FEATURES);
        m.put("updatedAt", s.getUpdatedAt());
        return m;
    }

    String webhookUrl(String path) {
        String b = publicUrl == null || publicUrl.isBlank() ? "https://<your-server>" : publicUrl.replaceAll("/+$", "");
        return b + path;
    }

    public record KeysRequest(String publishableKey, String secretKey, String webhookSecret, Boolean clearSecretKey,
                              Boolean clearWebhookSecret) {
    }

    public record SettingsRequest(String publishableKey, String secretKey, String webhookSecret, Boolean clearSecretKey,
                                  Boolean clearWebhookSecret, Boolean subscriptionsRequired, Integer graceDays, String currency) {
    }

    @Transactional
    public Map<String, Object> updateSettings(SettingsRequest r) {
        PaymentSettings s = settings();
        String pk = applyKeys(r.publishableKey(), r.secretKey(), r.webhookSecret(), r.clearSecretKey(), r.clearWebhookSecret(),
                s.getPublishableKey(), s::setPublishableKey, s::setSecretKey, s::setWebhookSecret, box.decrypt(s.getSecretKey()));
        s.setPublishableKey(pk);
        if (r.subscriptionsRequired() != null) {
            if (r.subscriptionsRequired() && box.decrypt(s.getSecretKey()).isEmpty()) {
                throw new IllegalArgumentException("Add the Stripe secret key before turning on subscriptions.");
            }
            s.setSubscriptionsRequired(r.subscriptionsRequired());
        }
        if (r.graceDays() != null) {
            if (r.graceDays() < 0 || r.graceDays() > 30) throw new IllegalArgumentException("Grace period must be 0 to 30 days.");
            s.setGraceDays(r.graceDays());
        }
        if (r.currency() != null && !r.currency().isBlank()) s.setCurrency(currency(r.currency()));
        settingsRepo.save(s);
        return settingsView();
    }

    /** Shared key handling for the platform and studio settings. Returns the publishable key to keep. */
    String applyKeys(String pk, String sk, String wh, Boolean clearSk, Boolean clearWh, String currentPk,
                     java.util.function.Consumer<String> setPk, java.util.function.Consumer<String> setSk,
                     java.util.function.Consumer<String> setWh, String currentSk) {
        String newPk = currentPk;
        if (pk != null) {
            String p = pk.trim();
            if (!p.isEmpty() && !p.startsWith("pk_")) throw new IllegalArgumentException("The publishable key starts with pk_test_ or pk_live_.");
            newPk = p.isEmpty() ? null : p;
        }
        String effectiveSk = currentSk;
        if (Boolean.TRUE.equals(clearSk)) {
            setSk.accept(null);
            effectiveSk = "";
        } else if (sk != null && !sk.isBlank()) {
            String k = sk.trim();
            if (!(k.startsWith("sk_") || k.startsWith("rk_"))) {
                throw new IllegalArgumentException("The secret key starts with sk_test_ or sk_live_ (or a restricted rk_ key).");
            }
            setSk.accept(box.encrypt(k));
            effectiveSk = k;
        }
        if (Boolean.TRUE.equals(clearWh)) setWh.accept(null);
        else if (wh != null && !wh.isBlank()) {
            if (!wh.trim().startsWith("whsec_")) throw new IllegalArgumentException("The webhook signing secret starts with whsec_.");
            setWh.accept(box.encrypt(wh));
        }
        String m1 = StripeClient.mode(newPk);
        String m2 = StripeClient.mode(effectiveSk);
        if (m1 != null && m2 != null && !m1.equals(m2)) {
            throw new IllegalArgumentException("The publishable and secret keys must both be test keys or both be live keys.");
        }
        return newPk;
    }

    /** Calls Stripe with the saved key. */
    public Map<String, Object> testKey(String key) {
        Map<String, Object> m = new LinkedHashMap<>();
        try {
            JsonNode acct = stripe.get(key, "/v1/account");
            m.put("success", true);
            String name = acct.path("settings").path("dashboard").path("display_name").asText(
                    acct.path("business_profile").path("name").asText(""));
            m.put("message", "Connected to Stripe" + (name.isBlank() ? "" : " (" + name + ")") + " in "
                    + Objects.requireNonNullElse(StripeClient.mode(key), "unknown") + " mode.");
            m.put("mode", StripeClient.mode(key));
        } catch (StripeException e) {
            m.put("success", false);
            m.put("message", e.getMessage());
        }
        return m;
    }

    public Map<String, Object> testPlatform() {
        return testKey(platformKey());
    }

    static String currency(String c) {
        String x = c.trim().toLowerCase(Locale.ROOT);
        if (!x.matches("[a-z]{3}")) throw new IllegalArgumentException("Currency is a 3-letter code such as usd.");
        return x;
    }

    // ------------------------------------------------------------------ plans

    public record PlanRequest(String name, String description, Audience audience, Double price, String currency,
                              SubscriptionPlan.Interval interval, Integer trialDays, SubscriptionPlan.SeatPricing seatPricing,
                              Integer seatLimit, List<String> features, Boolean active, Integer sortOrder,
                              Long salonId, Integer discountPercent, Boolean waiveDeposit, Integer bookAheadDays,
                              String perksText) {
    }

    /** Admins manage every plan; a studio's manager manages that studio's client memberships. */
    void requireCanManagePlan(Audience audience, Long salonId) {
        UserPrincipal p = access.current();
        if (AccessRules.isAdmin(p)) return;
        boolean ownStudio = p.getActiveRole() == Role.ROLE_MANAGER && audience == Audience.CLIENT
                && salonId != null && salonId.equals(p.getSalonId());
        if (!ownStudio) throw new AccessDeniedException("Only an admin, or this studio's manager for its client memberships, can change this plan.");
    }

    /** A studio's client memberships (all, including hidden) for its manager or an admin. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> studioPlans(Long salonId) {
        requireCanManagePlan(Audience.CLIENT, salonId);
        return plans.findAllByOrderBySortOrderAscIdAsc().stream()
                .filter(x -> x.getAudience() == Audience.CLIENT && salonId.equals(x.getSalonId()))
                .map(this::planView).toList();
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> plans(boolean all) {
        return plans.findAllByOrderBySortOrderAscIdAsc().stream()
                .filter(p -> all || Boolean.TRUE.equals(p.getActive()))
                .map(this::planView).toList();
    }

    @Transactional
    public Map<String, Object> savePlan(Long id, PlanRequest r) {
        SubscriptionPlan p = id == null ? new SubscriptionPlan()
                : plans.findById(id).orElseThrow(() -> new IllegalArgumentException("Plan not found"));
        if (id != null) requireCanManagePlan(p.getAudience(), p.getSalonId());
        requireCanManagePlan(r.audience(), r.audience() == Audience.CLIENT ? r.salonId() : null);
        if (r.name() == null || r.name().isBlank()) throw new IllegalArgumentException("Give the plan a name.");
        if (r.name().trim().length() > 80) throw new IllegalArgumentException("Keep the plan name under 80 characters.");
        if (r.audience() == null) throw new IllegalArgumentException("Choose who the plan is for: Individual or School.");
        if (r.price() == null || r.price() < 0 || r.price() > 100000) throw new IllegalArgumentException("Enter a price between 0 and 100,000.");
        if (r.interval() == null) throw new IllegalArgumentException("Choose monthly or yearly billing.");
        if (r.trialDays() != null && (r.trialDays() < 0 || r.trialDays() > 365)) throw new IllegalArgumentException("Free trial must be 0 to 365 days.");
        if (r.seatLimit() != null && r.seatLimit() < 1) throw new IllegalArgumentException("Seat limit must be at least 1.");
        List<String> feats = r.features() == null ? List.of() : r.features().stream().filter(FEATURES::containsKey).distinct().toList();
        boolean client = r.audience() == Audience.CLIENT;
        if (!client && feats.isEmpty()) throw new IllegalArgumentException("Choose at least one thing the plan includes.");
        if (client) {
            if (r.salonId() != null && salons.findById(r.salonId()).isEmpty()) throw new IllegalArgumentException("Studio not found.");
            if (r.discountPercent() != null && (r.discountPercent() < 0 || r.discountPercent() > 100)) {
                throw new IllegalArgumentException("Discount must be 0 to 100%.");
            }
            if (r.bookAheadDays() != null && (r.bookAheadDays() < 0 || r.bookAheadDays() > 365)) {
                throw new IllegalArgumentException("Extra booking days must be 0 to 365.");
            }
            boolean anyPerk = (r.discountPercent() != null && r.discountPercent() > 0) || Boolean.TRUE.equals(r.waiveDeposit())
                    || (r.bookAheadDays() != null && r.bookAheadDays() > 0) || (r.perksText() != null && !r.perksText().isBlank());
            if (!anyPerk) throw new IllegalArgumentException("Give the membership at least one perk.");
            if (r.perksText() != null && r.perksText().length() > 1000) throw new IllegalArgumentException("Keep the perks under 1,000 characters.");
        }
        if (p.getId() != null && !Objects.equals(p.getSalonId(), client ? r.salonId() : null) && hasSubscribers(p.getId())) {
            throw new IllegalArgumentException("This membership has members, so it can't move to another studio. Create a new one instead.");
        }
        if (p.getId() != null && p.getAudience() != r.audience() && hasSubscribers(p.getId())) {
            throw new IllegalArgumentException("This plan has subscribers, so it can't switch between Individual and School. Create a new plan instead.");
        }
        p.setName(r.name().trim());
        p.setDescription(r.description() == null || r.description().isBlank() ? null : r.description().trim());
        p.setAudience(r.audience());
        p.setPriceCents(Math.round(r.price() * 100));
        p.setCurrency(r.currency() == null || r.currency().isBlank() ? Objects.requireNonNullElse(settings().getCurrency(), "usd") : currency(r.currency()));
        p.setInterval(r.interval());
        p.setTrialDays(r.trialDays() == null || r.trialDays() == 0 ? null : r.trialDays());
        p.setSeatPricing(r.audience() == Audience.SCHOOL ? Objects.requireNonNullElse(r.seatPricing(), SubscriptionPlan.SeatPricing.FLAT) : null);
        p.setSeatLimit(r.audience() == Audience.SCHOOL && p.getSeatPricing() == SubscriptionPlan.SeatPricing.FLAT ? r.seatLimit() : null);
        p.setFeatures(String.join(",", feats));
        p.setSalonId(client ? r.salonId() : null);
        p.setDiscountPercent(client && r.discountPercent() != null && r.discountPercent() > 0 ? r.discountPercent() : null);
        p.setWaiveDeposit(client && Boolean.TRUE.equals(r.waiveDeposit()) ? Boolean.TRUE : null);
        p.setBookAheadDays(client && r.bookAheadDays() != null && r.bookAheadDays() > 0 ? r.bookAheadDays() : null);
        p.setPerksText(client && r.perksText() != null && !r.perksText().isBlank() ? r.perksText().trim() : null);
        p.setActive(r.active() == null || r.active());
        p.setSortOrder(r.sortOrder() == null ? 100 : r.sortOrder());
        p = plans.save(p);
        String key = keyFor(p);
        if (!key.isEmpty()) {
            try {
                ensurePrice(p, key);
            } catch (StripeException e) {
                log.warn("Plan {} saved but not synced to Stripe: {}", p.getId(), e.getMessage());
            }
        }
        return planView(p);
    }

    @Transactional
    public Map<String, Object> deletePlan(Long id) {
        SubscriptionPlan p = plans.findById(id).orElseThrow(() -> new IllegalArgumentException("Plan not found"));
        requireCanManagePlan(p.getAudience(), p.getSalonId());
        if (hasSubscribers(id)) {
            p.setActive(false);
            plans.save(p);
            return Map.of("deleted", false, "message", "This plan has subscribers, so it was hidden instead of deleted. Current subscribers keep it.");
        }
        plans.delete(p);
        return Map.of("deleted", true, "message", "Plan deleted.");
    }

    private boolean hasSubscribers(Long planId) {
        return subs.findAll().stream().anyMatch(s -> planId.equals(s.getPlanId()));
    }

    /** Makes sure the plan has a Stripe product and a price matching its current amount and interval. */
    String ensurePrice(SubscriptionPlan p, String key) {
        if (p.getStripeProductId() == null) {
            Map<String, String> f = StripeClient.form();
            f.put("name", productName(p));
            if (p.getDescription() != null) f.put("description", p.getDescription());
            f.put("metadata[plan_id]", String.valueOf(p.getId()));
            p.setStripeProductId(stripe.post(key, "/v1/products", f).path("id").asText());
        } else {
            Map<String, String> f = StripeClient.form();
            f.put("name", productName(p));
            stripe.post(key, "/v1/products/" + p.getStripeProductId(), f);
        }
        String priceKey = p.getPriceCents() + "|" + p.getCurrency() + "|" + p.getInterval() + "|" + p.getSeatPricing();
        if (p.getStripePriceId() == null || !priceKey.equals(p.getStripePriceKey())) {
            Map<String, String> f = StripeClient.form();
            f.put("product", p.getStripeProductId());
            f.put("unit_amount", String.valueOf(p.getPriceCents()));
            f.put("currency", p.getCurrency());
            f.put("recurring[interval]", p.getInterval() == SubscriptionPlan.Interval.YEAR ? "year" : "month");
            f.put("metadata[plan_id]", String.valueOf(p.getId()));
            String old = p.getStripePriceId();
            p.setStripePriceId(stripe.post(key, "/v1/prices", f).path("id").asText());
            p.setStripePriceKey(priceKey);
            if (old != null) {
                Map<String, String> off = StripeClient.form();
                off.put("active", "false");
                try {
                    stripe.post(key, "/v1/prices/" + old, off);
                } catch (StripeException ignored) {
                }
            }
        }
        plans.save(p);
        return p.getStripePriceId();
    }

    String productName(SubscriptionPlan p) {
        if (p.getSalonId() != null) {
            return salons.findById(p.getSalonId()).map(Salon::getName).orElse("Studio") + " " + p.getName();
        }
        return "Vela Muse " + p.getName();
    }

    Map<String, Object> planView(SubscriptionPlan p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("name", p.getName());
        m.put("description", p.getDescription());
        m.put("audience", p.getAudience());
        m.put("price", p.getPriceCents() / 100.0);
        m.put("currency", p.getCurrency());
        m.put("interval", p.getInterval());
        m.put("trialDays", p.getTrialDays() == null ? 0 : p.getTrialDays());
        m.put("seatPricing", p.getSeatPricing());
        m.put("seatLimit", p.getSeatLimit());
        List<String> feats = features(p);
        m.put("features", feats);
        m.put("featureLabels", feats.stream().map(FEATURES::get).toList());
        m.put("active", Boolean.TRUE.equals(p.getActive()));
        m.put("sortOrder", p.getSortOrder());
        m.put("syncedToStripe", p.getStripePriceId() != null);
        m.put("salonId", p.getSalonId());
        m.put("salonName", p.getSalonId() == null ? null : salons.findById(p.getSalonId()).map(Salon::getName).orElse(null));
        m.put("discountPercent", p.getDiscountPercent() == null ? 0 : p.getDiscountPercent());
        m.put("waiveDeposit", Boolean.TRUE.equals(p.getWaiveDeposit()));
        m.put("bookAheadDays", p.getBookAheadDays() == null ? 0 : p.getBookAheadDays());
        m.put("perksText", p.getPerksText());
        m.put("perks", perkLines(p));
        return m;
    }

    /** Everything a client membership gives, as short lines for the apps. */
    static List<String> perkLines(SubscriptionPlan p) {
        List<String> out = new ArrayList<>();
        if (p.getDiscountPercent() != null && p.getDiscountPercent() > 0) out.add(p.getDiscountPercent() + "% off services");
        if (Boolean.TRUE.equals(p.getWaiveDeposit())) out.add("No deposit when booking");
        if (p.getBookAheadDays() != null && p.getBookAheadDays() > 0) out.add("Book " + p.getBookAheadDays() + " extra days ahead");
        if (p.getPerksText() != null) {
            Arrays.stream(p.getPerksText().split("\\r?\\n")).map(String::trim).filter(x -> !x.isEmpty()).forEach(out::add);
        }
        return out;
    }

    /** The best perks a client has at a studio from their active memberships (platform-wide or that studio's). */
    public record Perks(int discountPercent, boolean waiveDeposit, int bookAheadDays, List<String> memberships) {
        public static final Perks NONE = new Perks(0, false, 0, List.of());
    }

    @Transactional(readOnly = true)
    public Perks perksFor(Long clientUserId, Long salonId) {
        if (clientUserId == null) return Perks.NONE;
        int discount = 0;
        boolean waive = false;
        int ahead = 0;
        List<String> names = new ArrayList<>();
        int grace = settingsGrace();
        for (Subscription x : subs.findByOwnerUserIdAndAudience(clientUserId, Audience.CLIENT)) {
            if (!live(x, grace)) continue;
            if (x.getAccountSalonId() != null && !x.getAccountSalonId().equals(salonId)) continue;
            SubscriptionPlan plan = plans.findById(x.getPlanId()).orElse(null);
            if (plan == null) continue;
            names.add(plan.getName());
            discount = Math.max(discount, plan.getDiscountPercent() == null ? 0 : plan.getDiscountPercent());
            waive = waive || Boolean.TRUE.equals(plan.getWaiveDeposit());
            ahead = Math.max(ahead, plan.getBookAheadDays() == null ? 0 : plan.getBookAheadDays());
        }
        return new Perks(discount, waive, ahead, names);
    }

    int settingsGrace() {
        Integer g = settings().getGraceDays();
        return g == null ? 3 : g;
    }

    static List<String> features(SubscriptionPlan p) {
        if (p == null || p.getFeatures() == null || p.getFeatures().isBlank()) return List.of();
        return Arrays.stream(p.getFeatures().split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    // ------------------------------------------------------------------ access (entitlement)

    /** What a signed-in person may use right now. */
    public record Access(boolean required, boolean exempt, boolean active, String source, Subscription individual,
                         Subscription school, Set<String> features) {
        public boolean allows(String feature) {
            return !required || exempt || (active && features.contains(feature));
        }
    }

    @Transactional(readOnly = true)
    public Access accessFor(UserPrincipal p) {
        PaymentSettings s = settings();
        boolean required = Boolean.TRUE.equals(s.getSubscriptionsRequired());
        Role role = p.getActiveRole();
        boolean exempt = role == Role.ROLE_CLIENT || role == Role.ROLE_ADMIN;
        int grace = s.getGraceDays() == null ? 3 : s.getGraceDays();
        Subscription individual = role == Role.ROLE_STUDENT ? null
                : subs.findByOwnerUserIdOrderByIdDesc(p.getUserId()).stream()
                .filter(x -> x.getAudience() == Audience.INDIVIDUAL && live(x, grace)).findFirst().orElse(null);
        Subscription school = p.getSalonId() == null ? null
                : subs.findBySalonIdAndAudienceOrderByIdDesc(p.getSalonId(), Audience.SCHOOL).stream()
                .filter(x -> live(x, grace)).findFirst().orElse(null);
        Set<String> feats = new LinkedHashSet<>();
        if (individual != null) feats.addAll(features(plans.findById(individual.getPlanId()).orElse(null)));
        if (school != null) feats.addAll(features(plans.findById(school.getPlanId()).orElse(null)));
        boolean active = individual != null || school != null;
        String source = exempt ? "EXEMPT" : individual != null ? "INDIVIDUAL" : school != null ? "SCHOOL" : "NONE";
        return new Access(required, exempt, active, source, individual, school, feats);
    }

    static boolean live(Subscription x, int graceDays) {
        if (LIVE.contains(x.getStatus())) {
            return x.getStatus() != Subscription.Status.MANUAL || x.getCurrentPeriodEnd() == null
                    || x.getCurrentPeriodEnd().isAfter(LocalDateTime.now());
        }
        if (x.getStatus() == Subscription.Status.PAST_DUE) {
            LocalDateTime since = x.getPastDueSince() != null ? x.getPastDueSince() : x.getUpdatedAt();
            return since != null && since.plusDays(graceDays).isAfter(LocalDateTime.now());
        }
        return false;
    }

    /** Throws PlanRequiredException when subscriptions are required and this person's plan doesn't include the feature. */
    public void requireFeature(UserPrincipal p, String feature) {
        Access a = accessFor(p);
        if (a.allows(feature)) return;
        if (!a.active()) {
            throw new PlanRequiredException(p.getActiveRole() == Role.ROLE_STUDENT
                    ? "Your school's plan isn't active. Please ask your school to renew it."
                    : "You need an active plan to do this. Choose a plan under Your plan.");
        }
        throw new PlanRequiredException("Your plan doesn't include " + FEATURES.getOrDefault(feature, feature).toLowerCase(Locale.ROOT)
                + ". Choose a plan that does under Your plan.");
    }

    /** The "Your plan" page. */
    @Transactional(readOnly = true)
    public Map<String, Object> me() {
        UserPrincipal p = access.current();
        Access a = accessFor(p);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("required", a.required());
        m.put("exempt", a.exempt());
        m.put("active", a.active());
        m.put("source", a.source());
        m.put("features", a.features());
        m.put("individual", a.individual() == null ? null : subView(a.individual()));
        m.put("school", a.school() == null ? null : subView(a.school()));
        boolean canSchool = canManageSchool(p, p.getSalonId());
        m.put("canManageSchool", canSchool);
        m.put("salonId", p.getSalonId());
        m.put("paymentsReady", !platformKey().isEmpty());
        Role role = p.getActiveRole();
        boolean individualBuyer = role == Role.ROLE_STYLIST || role == Role.ROLE_MANAGER;
        m.put("plans", individualBuyer ? plans(false).stream().filter(x -> x.get("audience") == Audience.INDIVIDUAL).toList() : List.of());
        m.put("schoolPlans", canSchool ? plans(false).stream().filter(x -> x.get("audience") == Audience.SCHOOL).toList() : List.of());
        if (role == Role.ROLE_CLIENT) {
            int grace = settingsGrace();
            m.put("memberships", subs.findByOwnerUserIdAndAudience(p.getUserId(), Audience.CLIENT).stream()
                    .filter(x -> live(x, grace)).map(this::subView).toList());
            List<Map<String, Object>> clientPlans = plans(false).stream().filter(x -> x.get("audience") == Audience.CLIENT).toList();
            m.put("clientPlans", clientPlans.stream().filter(x -> x.get("salonId") == null).toList());
            // Only studios that take card payments can sell their memberships.
            m.put("studioPlans", clientPlans.stream()
                    .filter(x -> x.get("salonId") != null && !studioKey((Long) x.get("salonId")).isEmpty()).toList());
        }
        if (p.getSalonId() != null && canSchool) m.put("seatsUsed", seatsUsed(p.getSalonId()));
        return m;
    }

    boolean canManageSchool(UserPrincipal p, Long salonId) {
        if (AccessRules.isAdmin(p)) return true;
        return salonId != null && p.getActiveRole() == Role.ROLE_MANAGER && salonId.equals(p.getSalonId());
    }

    /** Instructors (stylists, managers) and students at a salon. */
    int seatsUsed(Long salonId) {
        Set<Long> ids = new HashSet<>();
        for (Role r : List.of(Role.ROLE_STUDENT, Role.ROLE_STYLIST, Role.ROLE_MANAGER)) {
            users.findBySalonIdAndRole(salonId, r).stream().filter(User::isActive).forEach(u -> ids.add(u.getUserId()));
        }
        return ids.size();
    }

    Map<String, Object> subView(Subscription s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("planId", s.getPlanId());
        m.put("planName", s.getPlanName());
        m.put("audience", s.getAudience());
        m.put("status", s.getStatus());
        m.put("seats", s.getSeats());
        m.put("currentPeriodEnd", s.getCurrentPeriodEnd());
        m.put("trialEnd", s.getTrialEnd());
        m.put("cancelAtPeriodEnd", Boolean.TRUE.equals(s.getCancelAtPeriodEnd()));
        m.put("manual", s.getStatus() == Subscription.Status.MANUAL);
        m.put("canManageBilling", s.getStripeCustomerId() != null);
        m.put("salonId", s.getSalonId());
        m.put("salonName", s.getSalonId() == null ? null : salons.findById(s.getSalonId()).map(Salon::getName).orElse(null));
        m.put("ownerUserId", s.getOwnerUserId());
        m.put("accountSalonId", s.getAccountSalonId());
        m.put("accountSalonName", s.getAccountSalonId() == null ? null
                : salons.findById(s.getAccountSalonId()).map(Salon::getName).orElse(null));
        m.put("ownerName", s.getOwnerUserId() == null ? null : users.findById(s.getOwnerUserId()).map(User::getFullName).orElse(null));
        m.put("note", s.getNote());
        m.put("createdAt", s.getCreatedAt());
        return m;
    }

    // ------------------------------------------------------------------ checkout and billing portal

    public record CheckoutRequest(Long planId, Integer seats, Long salonId) {
    }

    @Transactional
    public Map<String, Object> checkout(CheckoutRequest r) {
        UserPrincipal p = access.current();
        SubscriptionPlan plan = plans.findById(r.planId() == null ? -1 : r.planId())
                .filter(x -> Boolean.TRUE.equals(x.getActive()))
                .orElseThrow(() -> new IllegalArgumentException("That plan isn't available."));
        String key = keyFor(plan);
        if (key.isEmpty()) {
            throw new IllegalArgumentException(plan.getSalonId() != null
                    ? "This studio isn't taking online payments yet." : "Payments aren't set up yet. Please ask your admin.");
        }
        User me = users.findById(p.getUserId()).orElseThrow();
        Long salonId = null;
        int quantity = 1;
        Integer seats = null;
        if (plan.getAudience() == Audience.CLIENT) {
            if (p.getActiveRole() != Role.ROLE_CLIENT) throw new AccessDeniedException("Memberships are for clients.");
            int grace = settingsGrace();
            boolean already = subs.findByOwnerUserIdAndAudience(p.getUserId(), Audience.CLIENT).stream()
                    .anyMatch(x -> live(x, grace) && Objects.equals(x.getAccountSalonId(), plan.getSalonId()));
            if (already) {
                throw new IllegalArgumentException(plan.getSalonId() != null
                        ? "You already have a membership with this studio. Manage it under Membership."
                        : "You already have a Vela Muse membership. Manage it under Membership.");
            }
        } else if (plan.getAudience() == Audience.INDIVIDUAL) {
            if (p.getActiveRole() != Role.ROLE_STYLIST && p.getActiveRole() != Role.ROLE_MANAGER) {
                throw new AccessDeniedException("Individual plans are for stylists.");
            }
            Access a = accessFor(p);
            if (a.individual() != null) throw new IllegalArgumentException("You already have an active plan. Manage it under Your plan.");
        } else {
            salonId = r.salonId() != null ? r.salonId() : p.getSalonId();
            if (!canManageSchool(p, salonId)) throw new AccessDeniedException("Only the school's manager or an admin can buy a school plan.");
            Long sid = salonId;
            boolean hasLive = subs.findBySalonIdAndAudienceOrderByIdDesc(sid, Audience.SCHOOL).stream()
                    .anyMatch(x -> live(x, 0));
            if (hasLive) throw new IllegalArgumentException("This school already has an active plan. Manage it under Your plan.");
            if (plan.getSeatPricing() == SubscriptionPlan.SeatPricing.PER_SEAT) {
                quantity = r.seats() != null && r.seats() > 0 ? r.seats() : Math.max(1, seatsUsed(sid));
                if (quantity > 5000) throw new IllegalArgumentException("Please contact us for more than 5,000 seats.");
                seats = quantity;
            } else {
                seats = plan.getSeatLimit();
            }
        }
        String priceId = ensurePrice(plan, key);
        Map<String, String> f = StripeClient.form();
        f.put("mode", "subscription");
        f.put("line_items[0][price]", priceId);
        f.put("line_items[0][quantity]", String.valueOf(quantity));
        f.put("success_url", web() + "/payment/return?kind=subscription&ref=" + plan.getId() + "&session_id={CHECKOUT_SESSION_ID}");
        f.put("cancel_url", web() + (plan.getAudience() == Audience.CLIENT ? "/app/membership" : "/app/plan") + "?checkout=canceled");
        f.put("client_reference_id", String.valueOf(p.getUserId()));
        f.put("allow_promotion_codes", "true");
        String customer = plan.getAudience() == Audience.CLIENT
                ? subs.findByOwnerUserIdAndAudience(p.getUserId(), Audience.CLIENT).stream()
                .filter(x -> Objects.equals(x.getAccountSalonId(), plan.getSalonId()))
                .map(Subscription::getStripeCustomerId).filter(Objects::nonNull).findFirst().orElse(null)
                : existingCustomer(p.getUserId(), salonId);
        if (customer != null) f.put("customer", customer);
        else if (me.getEmail() != null && me.getEmail().contains("@")) f.put("customer_email", me.getEmail());
        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("plan_id", String.valueOf(plan.getId()));
        meta.put("audience", plan.getAudience().name());
        meta.put("user_id", String.valueOf(p.getUserId()));
        if (salonId != null) meta.put("salon_id", String.valueOf(salonId));
        if (seats != null) meta.put("seats", String.valueOf(seats));
        if (plan.getSalonId() != null) meta.put("account_salon_id", String.valueOf(plan.getSalonId()));
        meta.forEach((k, v) -> {
            f.put("metadata[" + k + "]", v);
            f.put("subscription_data[metadata][" + k + "]", v);
        });
        boolean hadBefore = plan.getAudience() == Audience.CLIENT
                ? subs.findByOwnerUserIdAndAudience(p.getUserId(), Audience.CLIENT).stream()
                .anyMatch(x -> Objects.equals(x.getAccountSalonId(), plan.getSalonId()))
                : hadSubscription(p.getUserId(), salonId, plan.getAudience());
        if (plan.getTrialDays() != null && plan.getTrialDays() > 0 && !hadBefore) {
            f.put("subscription_data[trial_period_days]", String.valueOf(plan.getTrialDays()));
        }
        JsonNode session = stripe.post(key, "/v1/checkout/sessions", f);
        return Map.of("url", session.path("url").asText(), "sessionId", session.path("id").asText());
    }

    private String existingCustomer(Long userId, Long salonId) {
        List<Subscription> list = salonId != null
                ? subs.findBySalonIdAndAudienceOrderByIdDesc(salonId, Audience.SCHOOL)
                : subs.findByOwnerUserIdOrderByIdDesc(userId).stream().filter(x -> x.getAudience() == Audience.INDIVIDUAL).toList();
        return list.stream().map(Subscription::getStripeCustomerId).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private boolean hadSubscription(Long userId, Long salonId, Audience audience) {
        return audience == Audience.SCHOOL
                ? !subs.findBySalonIdAndAudienceOrderByIdDesc(salonId, Audience.SCHOOL).isEmpty()
                : subs.findByOwnerUserIdOrderByIdDesc(userId).stream().anyMatch(x -> x.getAudience() == Audience.INDIVIDUAL);
    }

    /** Stripe's own page where people change their card, see invoices and cancel. */
    @Transactional(readOnly = true)
    public Map<String, Object> portal(Long salonId) {
        UserPrincipal p = access.current();
        String key = platformKey();
        if (key.isEmpty()) throw new IllegalArgumentException("Payments aren't set up yet.");
        String customer;
        if (salonId != null) {
            if (!canManageSchool(p, salonId)) throw new AccessDeniedException("Only the school's manager or an admin can manage its plan.");
            customer = existingCustomer(null, salonId);
        } else {
            customer = existingCustomer(p.getUserId(), null);
        }
        if (customer == null) throw new IllegalArgumentException("There's no card billing to manage for this plan.");
        Map<String, String> f = StripeClient.form();
        f.put("customer", customer);
        f.put("return_url", web() + "/app/plan");
        return Map.of("url", stripe.post(key, "/v1/billing_portal/sessions", f).path("url").asText());
    }

    /** Stripe's billing page for a client's membership (platform-wide, or with one studio). */
    @Transactional(readOnly = true)
    public Map<String, Object> membershipPortal(Long accountSalonId) {
        UserPrincipal p = access.current();
        String key = keyForAccount(accountSalonId);
        if (key.isEmpty()) throw new IllegalArgumentException("Payments aren't set up for this membership.");
        String customer = subs.findByOwnerUserIdAndAudience(p.getUserId(), Audience.CLIENT).stream()
                .filter(x -> Objects.equals(x.getAccountSalonId(), accountSalonId))
                .map(Subscription::getStripeCustomerId).filter(Objects::nonNull).findFirst().orElse(null);
        if (customer == null) throw new IllegalArgumentException("There's no card billing to manage for this membership.");
        Map<String, String> f = StripeClient.form();
        f.put("customer", customer);
        f.put("return_url", web() + "/app/membership");
        return Map.of("url", stripe.post(key, "/v1/billing_portal/sessions", f).path("url").asText());
    }

    /** After Stripe Checkout: reads the session from Stripe (the truth) and records the subscription. */
    @Transactional
    public Map<String, Object> verifySubscriptionCheckout(String sessionId, String planRef) {
        if (sessionId == null || !sessionId.startsWith("cs_")) throw new IllegalArgumentException("Unknown checkout.");
        Long planId = longOrNull(planRef);
        Long account = planId == null ? null : plans.findById(planId).map(SubscriptionPlan::getSalonId).orElse(null);
        String key = keyForAccount(account);
        JsonNode session = stripe.get(key, "/v1/checkout/sessions/" + sessionId);
        String subId = session.path("subscription").asText("");
        if (subId.isEmpty()) return Map.of("status", session.path("status").asText("open"), "active", false);
        Subscription s = syncSubscription(subId, key, account);
        return Map.of("status", "complete", "active", s != null && live(s, 0), "planName", s == null ? "" : s.getPlanName());
    }

    /** Copies one Stripe subscription into our records (creates it the first time). */
    @Transactional
    public Subscription syncSubscription(String stripeSubId) {
        return syncSubscription(stripeSubId, platformKey(), null);
    }

    /** Copies one Stripe subscription from the given account (platform, or a studio for its memberships). */
    @Transactional
    public Subscription syncSubscription(String stripeSubId, String key, Long accountSalonId) {
        JsonNode x = stripe.get(key, "/v1/subscriptions/" + stripeSubId);
        JsonNode meta = x.path("metadata");
        Long planId = longOrNull(meta.path("plan_id").asText(null));
        if (planId == null) {
            log.warn("Stripe subscription without our metadata, ignored");
            return null;
        }
        Subscription s = subs.findFirstByStripeSubscriptionId(stripeSubId).orElseGet(Subscription::new);
        SubscriptionPlan plan = plans.findById(planId).orElse(null);
        s.setStripeSubscriptionId(stripeSubId);
        s.setPlanId(planId);
        s.setPlanName(plan != null ? plan.getName() : s.getPlanName());
        s.setAudience(Audience.valueOf(meta.path("audience").asText("INDIVIDUAL")));
        s.setOwnerUserId(longOrNull(meta.path("user_id").asText(null)));
        s.setSalonId(longOrNull(meta.path("salon_id").asText(null)));
        JsonNode item = x.path("items").path("data").path(0);
        int qty = item.path("quantity").asInt(1);
        Integer seats;
        if (plan != null && plan.getSeatPricing() == SubscriptionPlan.SeatPricing.PER_SEAT) {
            seats = qty;
        } else {
            Long metaSeats = longOrNull(meta.path("seats").asText(null));
            seats = metaSeats == null ? null : metaSeats.intValue();
        }
        s.setSeats(seats);
        Subscription.Status old = s.getStatus();
        s.setStatus(status(x.path("status").asText("incomplete")));
        if (s.getStatus() == Subscription.Status.PAST_DUE && old != Subscription.Status.PAST_DUE) s.setPastDueSince(LocalDateTime.now());
        if (s.getStatus() != Subscription.Status.PAST_DUE) s.setPastDueSince(null);
        s.setCurrentPeriodEnd(time(x.path("current_period_end")));
        s.setTrialEnd(time(x.path("trial_end")));
        s.setCancelAtPeriodEnd(x.path("cancel_at_period_end").asBoolean(false));
        s.setAccountSalonId(accountSalonId);
        s.setStripeCustomerId(x.path("customer").isTextual() ? x.path("customer").asText() : x.path("customer").path("id").asText(null));
        return subs.save(s);
    }

    static Subscription.Status status(String stripeStatus) {
        try {
            return Subscription.Status.valueOf(stripeStatus.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Subscription.Status.INCOMPLETE;
        }
    }

    static LocalDateTime time(JsonNode epoch) {
        return epoch == null || epoch.isNull() || epoch.isMissingNode() || epoch.asLong(0) == 0 ? null
                : LocalDateTime.ofInstant(Instant.ofEpochSecond(epoch.asLong()), ZoneOffset.UTC);
    }

    static Long longOrNull(String v) {
        try {
            return v == null || v.isBlank() ? null : Long.valueOf(v.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The Stripe subscription an event is about ("" when it isn't about one). */
    static String subscriptionIdOf(JsonNode event) {
        JsonNode obj = event.path("data").path("object");
        return switch (event.path("type").asText()) {
            case "checkout.session.completed" -> obj.path("subscription").asText("");
            case "customer.subscription.created", "customer.subscription.updated", "customer.subscription.deleted" -> obj.path("id").asText("");
            case "invoice.paid", "invoice.payment_failed" -> obj.path("subscription").asText("");
            default -> "";
        };
    }

    /** Platform webhook: keeps subscriptions in step with Stripe (renewals, failures, cancellations). */
    @Transactional
    public void platformWebhook(String payload, String signature) {
        String secret = box.decrypt(settings().getWebhookSecret());
        if (!StripeClient.validSignature(payload, signature, secret)) throw new IllegalArgumentException("Invalid signature");
        JsonNode event = tools.jackson.databind.json.JsonMapper.builder().build().readTree(payload);
        String type = event.path("type").asText();
        if (packagePurchases.getIfAvailable() != null && packagePurchases.getObject().handleStripeEvent(event, null)) return;
        if (marketPayments.getIfAvailable() != null && marketPayments.getObject().handleStripeEvent(event)) return;
        String subId = subscriptionIdOf(event);
        if (!subId.isEmpty()) {
            try {
                syncSubscription(subId);
            } catch (StripeException e) {
                log.warn("Could not sync subscription from webhook: {}", e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ admin: all subscriptions

    @Transactional(readOnly = true)
    public List<Map<String, Object>> allSubscriptions() {
        return subs.findAllByOrderByIdDesc().stream().map(this::subView).toList();
    }

    public record ManualRequest(Long planId, Long userId, Long salonId, Integer seats, String until, String note) {
    }

    /** Admin gives a plan without card billing (for example a school paying by invoice). */
    @Transactional
    public Map<String, Object> grant(ManualRequest r) {
        SubscriptionPlan plan = plans.findById(r.planId() == null ? -1 : r.planId())
                .orElseThrow(() -> new IllegalArgumentException("Choose a plan."));
        Subscription s = new Subscription();
        s.setPlanId(plan.getId());
        s.setPlanName(plan.getName());
        s.setAudience(plan.getAudience());
        if (plan.getAudience() == Audience.SCHOOL) {
            if (r.salonId() == null || salons.findById(r.salonId()).isEmpty()) throw new IllegalArgumentException("Choose the school.");
            s.setSalonId(r.salonId());
            s.setSeats(r.seats() != null ? r.seats() : plan.getSeatLimit());
        } else {
            if (r.userId() == null || users.findById(r.userId()).isEmpty()) throw new IllegalArgumentException("Choose the person.");
            s.setOwnerUserId(r.userId());
            if (plan.getAudience() == Audience.CLIENT) s.setAccountSalonId(plan.getSalonId());
        }
        if (r.until() != null && !r.until().isBlank()) {
            try {
                s.setCurrentPeriodEnd(java.time.LocalDate.parse(r.until().trim()).atTime(23, 59));
            } catch (java.time.DateTimeException e) {
                throw new IllegalArgumentException("End date must look like 2027-06-30.");
            }
        }
        s.setStatus(Subscription.Status.MANUAL);
        s.setNote(r.note() == null || r.note().isBlank() ? null : r.note().trim());
        s.setCreatedBy(access.current().getEmail());
        return subView(subs.save(s));
    }

    /** Admin ends a plan: card plans stop at the end of the paid period, given plans stop now. */
    @Transactional
    public Map<String, Object> end(Long id) {
        Subscription s = subs.findById(id).orElseThrow(() -> new IllegalArgumentException("Subscription not found"));
        if (s.getStripeSubscriptionId() != null) {
            Map<String, String> f = StripeClient.form();
            f.put("cancel_at_period_end", "true");
            String key = keyForAccount(s.getAccountSalonId());
            stripe.post(key, "/v1/subscriptions/" + s.getStripeSubscriptionId(), f);
            return subView(syncSubscription(s.getStripeSubscriptionId(), key, s.getAccountSalonId()));
        }
        s.setStatus(Subscription.Status.CANCELED);
        return subView(subs.save(s));
    }

    /** For the admin screens. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> salonsBrief() {
        return salons.findAll().stream().map(x -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("salonId", x.getSalonId());
            m.put("name", x.getName());
            m.put("salonType", x.getSalonType());
            m.put("seatsUsed", seatsUsed(x.getSalonId()));
            return m;
        }).collect(Collectors.toList());
    }

    StudioPaymentSettingsRepository studioRepo() {
        return studioRepo;
    }
}
