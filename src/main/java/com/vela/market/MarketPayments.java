package com.vela.market;

import com.vela.billing.BillingService;
import com.vela.billing.StripeClient;
import com.vela.entity.Role;
import com.vela.entity.User;
import com.vela.notify.Notifier;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Money in the marketplace: buying a course (for yourself or for your school) through Stripe Checkout on the platform's
 * Stripe account, the Admin giving a course without payment, refunds, and educator payouts with Stripe Connect.
 * <p>
 * An educator's course is a destination charge: the buyer pays the platform, Stripe keeps the platform fee
 * (application_fee_amount) and sends the rest to the educator's connected Express account automatically.
 * Vela Muse's own courses stay with the platform.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MarketPayments {

    private final CourseRepository courses;
    private final CoursePurchaseRepository purchases;
    private final EducatorRepository educators;
    private final CourseAccess rules;
    private final MarketService market;
    private final BillingService billing;
    private final StripeClient stripe;
    private final UserRepository users;
    private final AccessRules access;
    private final Notifier notifier;

    String key() {
        return billing.sellerKey(null);
    }

    static long cents(Double amount) {
        return amount == null ? 0 : Math.round(amount * 100);
    }

    // ================================================================== buying

    public record BuyInput(Boolean forSchool) {}

    @Transactional
    public Map<String, Object> buy(Long courseId, BuyInput in) {
        UserPrincipal p = market.viewer();
        Course c = market.course(courseId);
        if (c.getStatus() != Course.Status.PUBLISHED || c.getAccess() != Course.Access.PAID || c.getPrice() == null) {
            throw new IllegalArgumentException("This course can't be bought");
        }
        boolean forSchool = in != null && Boolean.TRUE.equals(in.forSchool());
        if (forSchool) {
            if (!MarketService.mayBuyForSchool(p)) throw new AccessDeniedException("Only the school's manager or Director can buy for the school");
            if (rules.boughtForSalon(p.getSalonId(), c.getId())) throw new IllegalArgumentException("Your school already has this course");
        } else if (rules.bought(p, c.getId())) {
            throw new IllegalArgumentException("You already have this course");
        }
        if (rules.owns(p, c)) throw new IllegalArgumentException("This is your own course");
        String key = key();
        if (key.isEmpty()) throw new IllegalArgumentException("Payments aren't set up yet. Please ask Vela Muse.");
        Educator e = c.getEducatorId() == null ? null : educators.findById(c.getEducatorId()).orElse(null);
        if (e != null && (!Boolean.TRUE.equals(e.getPayoutsReady()) || e.getStripeAccountId() == null)) {
            throw new IllegalArgumentException("This educator can't take payments right now. Please try again later.");
        }
        long amount = cents(c.getPrice());
        int feePct = e == null ? 100 : market.feePercentFor(e);
        long fee = e == null ? amount : Math.round(amount * feePct / 100.0);
        CoursePurchase pp = purchases.save(CoursePurchase.builder().courseId(c.getId()).courseTitle(c.getTitle())
                .educatorId(c.getEducatorId()).buyerUserId(p.getUserId()).buyerName(p.getFullName())
                .salonId(forSchool ? p.getSalonId() : null).status(CoursePurchase.Status.PENDING)
                .amount(c.getPrice()).platformFee(fee / 100.0).educatorShare((amount - fee) / 100.0)
                .paidToAccount(e == null ? null : e.getStripeAccountId()).build());
        Map<String, String> f = StripeClient.form();
        f.put("mode", "payment");
        f.put("line_items[0][quantity]", "1");
        f.put("line_items[0][price_data][currency]", billing.currency());
        f.put("line_items[0][price_data][unit_amount]", String.valueOf(amount));
        f.put("line_items[0][price_data][product_data][name]", "Course: " + c.getTitle());
        f.put("line_items[0][price_data][product_data][description]",
                (forSchool ? "For everyone at " + market.salonName(p.getSalonId()) + ". " : "") + "By " + market.educatorName(c));
        f.put("success_url", billing.webAddress() + "/payment/return?kind=course&ref=" + pp.getId() + "&session_id={CHECKOUT_SESSION_ID}");
        f.put("cancel_url", billing.webAddress() + "/app/marketplace/" + c.getId() + "?checkout=canceled");
        f.put("client_reference_id", "course-" + pp.getId());
        f.put("metadata[course_purchase_id]", String.valueOf(pp.getId()));
        f.put("payment_intent_data[metadata][course_purchase_id]", String.valueOf(pp.getId()));
        if (e != null) {
            f.put("payment_intent_data[application_fee_amount]", String.valueOf(fee));
            f.put("payment_intent_data[transfer_data][destination]", e.getStripeAccountId());
        }
        f.put("expires_at", String.valueOf(Instant.now().getEpochSecond() + 60 * 60));
        users.findById(p.getUserId()).map(User::getEmail).filter(x -> x != null && x.contains("@")).ifPresent(x -> f.put("customer_email", x));
        JsonNode session = stripe.post(key, "/v1/checkout/sessions", f);
        pp.setStripeSessionId(session.path("id").asText());
        purchases.save(pp);
        return Map.of("url", session.path("url").asText(), "purchaseId", pp.getId());
    }

    /** The payment return page: reads the session from Stripe (the truth) and gives the course. */
    @Transactional
    public Map<String, Object> verify(String ref, String sessionId) {
        Long id;
        try {
            id = Long.valueOf(Objects.requireNonNull(ref).trim());
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Unknown course payment.");
        }
        CoursePurchase pp = purchases.findById(id).orElseThrow(() -> new IllegalArgumentException("Unknown course payment."));
        if (sessionId == null || !sessionId.equals(pp.getStripeSessionId())) throw new IllegalArgumentException("Unknown course payment.");
        if (pp.getStatus() == CoursePurchase.Status.PENDING) {
            JsonNode s = stripe.get(key(), "/v1/checkout/sessions/" + sessionId);
            if ("paid".equals(s.path("payment_status").asText())
                    && String.valueOf(pp.getId()).equals(s.path("metadata").path("course_purchase_id").asText())) {
                paid(pp, s);
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("purchaseId", pp.getId());
        m.put("courseId", pp.getCourseId());
        m.put("courseTitle", pp.getCourseTitle());
        m.put("status", pp.getStatus());
        m.put("active", pp.getStatus() == CoursePurchase.Status.PAID);
        m.put("amount", pp.getAmount());
        m.put("forSchool", pp.getSalonId() != null);
        return m;
    }

    /** A webhook event on the platform account. True when it was about the marketplace (handled here). */
    @Transactional
    public boolean handleStripeEvent(JsonNode event) {
        String type = event.path("type").asText();
        JsonNode obj = event.path("data").path("object");
        if ("account.updated".equals(type)) {
            String acct = obj.path("id").asText("");
            Educator e = educators.findByStripeAccountId(acct).orElse(null);
            if (e == null) return false;
            updateFromAccount(e, obj);
            return true;
        }
        String ref = obj.path("metadata").path("course_purchase_id").asText("");
        if (ref.isEmpty()) return false;
        CoursePurchase pp;
        try {
            pp = purchases.findById(Long.valueOf(ref)).orElse(null);
        } catch (NumberFormatException ex) {
            return true;
        }
        if (pp == null) return true;
        if (("checkout.session.completed".equals(type) || "checkout.session.async_payment_succeeded".equals(type))
                && "paid".equals(obj.path("payment_status").asText()) && pp.getStatus() == CoursePurchase.Status.PENDING) {
            paid(pp, obj);
        } else if ("checkout.session.expired".equals(type) && pp.getStatus() == CoursePurchase.Status.PENDING) {
            pp.setStatus(CoursePurchase.Status.CANCELED);
            purchases.save(pp);
        }
        return true;
    }

    void paid(CoursePurchase pp, JsonNode session) {
        pp.setStatus(CoursePurchase.Status.PAID);
        pp.setPaidAt(LocalDateTime.now());
        long total = session.path("amount_total").asLong(0);
        if (total > 0) pp.setAmount(total / 100.0);
        String pi = session.path("payment_intent").asText("");
        if (!pi.isEmpty()) pp.setPaymentIntentId(pi);
        purchases.save(pp);
        notifier.inbox(pp.getBuyerUserId(), "MARKET", "Course ready",
                "\"" + pp.getCourseTitle() + "\" is yours" + (pp.getSalonId() != null ? " and your school's" : "") + ". Open it in the Marketplace.", "market");
        if (pp.getEducatorId() != null) {
            educators.findById(pp.getEducatorId()).ifPresent(e -> notifier.inbox(e.getUserId(), "MARKET", "New sale",
                    "\"" + pp.getCourseTitle() + "\" was bought. Your share: " + money(pp.getEducatorShare()) + ".", "market"));
        }
    }

    static String money(Double d) {
        return d == null ? "$0.00" : String.format(Locale.US, "$%.2f", d);
    }

    // ================================================================== Admin: sales, refunds, giving

    Map<String, Object> saleJson(CoursePurchase x) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", x.getId());
        m.put("courseId", x.getCourseId());
        m.put("courseTitle", x.getCourseTitle());
        m.put("educatorName", x.getEducatorId() == null ? "Vela Muse"
                : educators.findById(x.getEducatorId()).map(Educator::getDisplayName).orElse("Educator"));
        m.put("buyerName", x.getBuyerName());
        m.put("salonId", x.getSalonId());
        m.put("salonName", market.salonName(x.getSalonId()));
        m.put("forLabel", x.getSalonId() == null ? x.getBuyerName() : "Everyone at " + market.salonName(x.getSalonId()));
        m.put("status", x.getStatus());
        m.put("statusLabel", switch (x.getStatus()) {
            case PENDING -> "Not paid yet";
            case PAID -> "Paid";
            case GIVEN -> "Given by Vela Muse";
            case CANCELED -> "Canceled";
            case REFUNDED -> "Refunded";
        });
        m.put("amount", x.getAmount());
        m.put("platformFee", x.getPlatformFee());
        m.put("educatorShare", x.getEducatorShare());
        m.put("paidOut", x.getPaidToAccount() != null);
        m.put("note", x.getNote());
        m.put("createdAt", x.getCreatedAt());
        m.put("paidAt", x.getPaidAt());
        m.put("refundedAt", x.getRefundedAt());
        return m;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> sales() {
        market.admin();
        List<CoursePurchase> all = purchases.findAllByOrderByIdDesc().stream()
                .filter(x -> x.getStatus() != CoursePurchase.Status.PENDING && x.getStatus() != CoursePurchase.Status.CANCELED).toList();
        double total = 0;
        double fees = 0;
        double shares = 0;
        for (CoursePurchase x : all) {
            if (x.getStatus() != CoursePurchase.Status.PAID) continue;
            total += x.getAmount() == null ? 0 : x.getAmount();
            fees += x.getPlatformFee() == null ? 0 : x.getPlatformFee();
            shares += x.getEducatorShare() == null ? 0 : x.getEducatorShare();
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("totals", Map.of("sales", round(total), "platform", round(fees), "educators", round(shares)));
        m.put("sales", all.stream().map(this::saleJson).toList());
        return m;
    }

    static double round(double d) {
        return Math.round(d * 100) / 100.0;
    }

    @Transactional
    public Map<String, Object> refund(Long id) {
        UserPrincipal p = market.admin();
        CoursePurchase x = purchases.findById(id == null ? -1 : id).orElseThrow(() -> new IllegalArgumentException("Sale not found"));
        if (x.getStatus() == CoursePurchase.Status.GIVEN) {
            x.setStatus(CoursePurchase.Status.REFUNDED);
            x.setRefundedAt(LocalDateTime.now());
            purchases.save(x);
            Map<String, Object> m = saleJson(x);
            m.put("message", "Access taken back");
            return m;
        }
        if (x.getStatus() != CoursePurchase.Status.PAID) throw new IllegalArgumentException("Only a paid sale can be refunded");
        if (x.getPaymentIntentId() == null) throw new IllegalArgumentException("Stripe has no payment for this sale. Refund it in Stripe.");
        Map<String, String> f = StripeClient.form();
        f.put("payment_intent", x.getPaymentIntentId());
        if (x.getPaidToAccount() != null) {
            // Take the educator's share back and return the platform fee too, so the buyer gets everything back.
            f.put("reverse_transfer", "true");
            f.put("refund_application_fee", "true");
        }
        f.put("metadata[course_purchase_id]", String.valueOf(x.getId()));
        stripe.post(key(), "/v1/refunds", f);
        x.setStatus(CoursePurchase.Status.REFUNDED);
        x.setRefundedAt(LocalDateTime.now());
        purchases.save(x);
        market.log("MARKET_REFUND", "Refunded \"" + x.getCourseTitle() + "\" " + money(x.getAmount()), "CoursePurchase", x.getId(), x.getCourseTitle(), p);
        notifier.inbox(x.getBuyerUserId(), "MARKET", "Refund", "Your payment for \"" + x.getCourseTitle() + "\" was refunded.", "market");
        if (x.getEducatorId() != null) {
            educators.findById(x.getEducatorId()).ifPresent(e -> notifier.inbox(e.getUserId(), "MARKET", "Sale refunded",
                    "A sale of \"" + x.getCourseTitle() + "\" was refunded; your share was taken back.", "market"));
        }
        Map<String, Object> m = saleJson(x);
        m.put("message", "Refunded " + money(x.getAmount()));
        return m;
    }

    @Transactional
    public Map<String, Object> give(MarketService.GiveInput in) {
        UserPrincipal p = market.admin();
        Course c = market.course(in.courseId());
        if (c.getStatus() != Course.Status.PUBLISHED) throw new IllegalArgumentException("Publish the course first");
        Long buyer;
        String buyerName;
        Long salonId = in.salonId();
        if (salonId != null) {
            String name = market.salonName(salonId);
            if (name == null) throw new IllegalArgumentException("Business not found");
            if (rules.boughtForSalon(salonId, c.getId())) throw new IllegalArgumentException(name + " already has this course");
            buyer = p.getUserId();
            buyerName = p.getFullName();
        } else {
            String email = MarketService.need(in.email(), 160, "Enter their email, or pick a school");
            User u = users.findByEmail(email.toLowerCase(Locale.ROOT)).or(() -> users.findByEmail(email))
                    .orElseThrow(() -> new IllegalArgumentException("No account with that email"));
            boolean has = purchases.findByCourseIdOrderByIdDesc(c.getId()).stream().anyMatch(x -> x.getSalonId() == null
                    && Objects.equals(x.getBuyerUserId(), u.getUserId())
                    && (x.getStatus() == CoursePurchase.Status.PAID || x.getStatus() == CoursePurchase.Status.GIVEN));
            if (has) throw new IllegalArgumentException(u.getFullName() + " already has this course");
            buyer = u.getUserId();
            buyerName = u.getFullName();
        }
        CoursePurchase x = purchases.save(CoursePurchase.builder().courseId(c.getId()).courseTitle(c.getTitle()).educatorId(c.getEducatorId())
                .buyerUserId(buyer).buyerName(buyerName).salonId(salonId).status(CoursePurchase.Status.GIVEN)
                .amount(0.0).platformFee(0.0).educatorShare(0.0).note(MarketService.clip(in.note(), 300)).paidAt(LocalDateTime.now()).build());
        market.log("MARKET_GIVEN", "Gave \"" + c.getTitle() + "\" to " + x.getBuyerName(), "CoursePurchase", x.getId(), c.getTitle(), p);
        if (salonId == null) {
            notifier.inbox(buyer, "MARKET", "A course for you", "Vela Muse gave you \"" + c.getTitle() + "\". Open it in the Marketplace.", "market");
        }
        Map<String, Object> m = saleJson(x);
        m.put("message", salonId == null ? "Given to " + buyerName : "Given to everyone at " + market.salonName(salonId));
        return m;
    }

    // ================================================================== educator payouts (Stripe Connect)

    Educator myEducator() {
        UserPrincipal p = access.current();
        Educator e = rules.educatorOf(p.getUserId());
        if (e == null || (e.getStatus() != Educator.Status.APPROVED && e.getStatus() != Educator.Status.SUSPENDED)) {
            throw new AccessDeniedException("Only approved educators have payouts");
        }
        return e;
    }

    void updateFromAccount(Educator e, JsonNode acct) {
        boolean ready = acct.path("charges_enabled").asBoolean(false) && acct.path("payouts_enabled").asBoolean(false);
        boolean was = Boolean.TRUE.equals(e.getPayoutsReady());
        e.setPayoutsReady(ready);
        educators.save(e);
        if (ready && !was) {
            notifier.inbox(e.getUserId(), "MARKET", "Payouts are ready", "You can now sell courses. Your share of each sale goes to your bank.", "market");
        }
    }

    @Transactional
    public Map<String, Object> payouts() {
        Educator e = myEducator();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hasAccount", e.getStripeAccountId() != null);
        m.put("feePercent", market.feePercentFor(e));
        m.put("paymentsSetUp", !key().isEmpty());
        if (e.getStripeAccountId() != null && !key().isEmpty()) {
            try {
                JsonNode a = stripe.get(key(), "/v1/accounts/" + e.getStripeAccountId());
                updateFromAccount(e, a);
                m.put("detailsSubmitted", a.path("details_submitted").asBoolean(false));
                m.put("chargesEnabled", a.path("charges_enabled").asBoolean(false));
                m.put("payoutsEnabled", a.path("payouts_enabled").asBoolean(false));
                List<String> due = new ArrayList<>();
                a.path("requirements").path("currently_due").forEach(x -> due.add(x.asText()));
                m.put("stillNeeded", due.size());
            } catch (StripeClient.StripeException ex) {
                m.put("error", ex.getMessage());
            }
        }
        m.put("ready", Boolean.TRUE.equals(e.getPayoutsReady()));
        m.put("statusLabel", Boolean.TRUE.equals(e.getPayoutsReady()) ? "Ready: you can sell courses"
                : e.getStripeAccountId() == null ? "Not set up" : "Stripe needs more details");
        return m;
    }

    /** Creates the educator's Stripe Express account (first time) and returns Stripe's sign-up link. */
    @Transactional
    public Map<String, Object> startPayouts() {
        Educator e = myEducator();
        String key = key();
        if (key.isEmpty()) throw new IllegalArgumentException("Payments aren't set up yet. Please ask Vela Muse.");
        if (e.getStripeAccountId() == null) {
            Map<String, String> f = StripeClient.form();
            f.put("type", "express");
            f.put("country", "US");
            users.findById(e.getUserId()).map(User::getEmail).filter(x -> x != null && x.contains("@")).ifPresent(x -> f.put("email", x));
            f.put("capabilities[card_payments][requested]", "true");
            f.put("capabilities[transfers][requested]", "true");
            f.put("business_type", "individual");
            f.put("business_profile[product_description]", "Beauty education courses on Vela Muse");
            f.put("metadata[educator_id]", String.valueOf(e.getId()));
            JsonNode a = stripe.post(key, "/v1/accounts", f);
            e.setStripeAccountId(a.path("id").asText());
            e.setPayoutsReady(false);
            educators.save(e);
        }
        Map<String, String> l = StripeClient.form();
        l.put("account", e.getStripeAccountId());
        l.put("refresh_url", billing.webAddress() + "/app/marketplace?tab=teach&payouts=again");
        l.put("return_url", billing.webAddress() + "/app/marketplace?tab=teach&payouts=back");
        l.put("type", "account_onboarding");
        JsonNode link = stripe.post(key, "/v1/account_links", l);
        return Map.of("url", link.path("url").asText());
    }

    /** A one-time link to the educator's Stripe Express dashboard (payouts, bank, tax forms). */
    @Transactional(readOnly = true)
    public Map<String, Object> payoutsDashboard() {
        Educator e = myEducator();
        if (e.getStripeAccountId() == null) throw new IllegalArgumentException("Set up payouts first");
        JsonNode link = stripe.post(key(), "/v1/accounts/" + e.getStripeAccountId() + "/login_links", StripeClient.form());
        return Map.of("url", link.path("url").asText());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> earnings() {
        UserPrincipal p = access.current();
        Educator e = rules.educatorOf(p.getUserId());
        if (e == null) throw new AccessDeniedException("Only educators have earnings");
        List<CoursePurchase> list = purchases.findByEducatorIdOrderByIdDesc(e.getId()).stream()
                .filter(x -> x.getStatus() == CoursePurchase.Status.PAID || x.getStatus() == CoursePurchase.Status.REFUNDED).toList();
        double gross = 0;
        double share = 0;
        double fees = 0;
        for (CoursePurchase x : list) {
            if (x.getStatus() != CoursePurchase.Status.PAID) continue;
            gross += x.getAmount() == null ? 0 : x.getAmount();
            share += x.getEducatorShare() == null ? 0 : x.getEducatorShare();
            fees += x.getPlatformFee() == null ? 0 : x.getPlatformFee();
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("totals", Map.of("sales", round(gross), "yourShare", round(share), "platformFee", round(fees), "count",
                list.stream().filter(x -> x.getStatus() == CoursePurchase.Status.PAID).count()));
        m.put("feePercent", market.feePercentFor(e));
        m.put("sales", list.stream().map(x -> {
            Map<String, Object> s = saleJson(x);
            s.remove("note");
            return s;
        }).toList());
        return m;
    }

    /** Who bought: the Admin and the school see it; used by the course detail. */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> myPurchases() {
        UserPrincipal p = market.viewer();
        List<CoursePurchase> list = new ArrayList<>(purchases.findByBuyerUserIdOrderByIdDesc(p.getUserId()));
        if (p.getSalonId() != null && AccessRules.has(p, Role.ROLE_MANAGER)) {
            purchases.findBySalonIdOrderByIdDesc(p.getSalonId()).stream().filter(x -> !list.contains(x)).forEach(list::add);
        }
        return list.stream().filter(x -> x.getStatus() == CoursePurchase.Status.PAID || x.getStatus() == CoursePurchase.Status.GIVEN
                || x.getStatus() == CoursePurchase.Status.REFUNDED).map(this::saleJson).toList();
    }
}
