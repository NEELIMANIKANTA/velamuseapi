package com.vela.billing;

import com.vela.billing.StripeClient.StripeException;
import com.vela.catalog.Booking;
import com.vela.catalog.BookingRepository;
import com.vela.catalog.CatalogService;
import com.vela.entity.Salon;
import com.vela.entity.User;
import com.vela.repository.SalonRepository;
import com.vela.repository.UserRepository;
import com.vela.security.AccessRules;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Appointment payments, studio by studio. Each studio has its own Stripe keys (set by the admin), so a
 * client's payment goes straight into that studio's Stripe account and bank. The studio chooses: no
 * payment, a deposit (fixed amount or percent) or the full price at booking. An unpaid booking holds its
 * time for 30 minutes (Stripe's shortest checkout), then frees it.
 */
@Slf4j
@Service
public class StudioPaymentService {

    static final int HOLD_MINUTES = 31;

    private final StudioPaymentSettingsRepository repo;
    private final SalonRepository salons;
    private final UserRepository users;
    private final BookingRepository bookings;
    private final BillingService billing;
    private final SecretBox box;
    private final StripeClient stripe;
    private final AccessRules access;
    private final CatalogService catalog;
    private final org.springframework.beans.factory.ObjectProvider<com.vela.home.PackagePurchaseService> packagePurchases;

    public StudioPaymentService(StudioPaymentSettingsRepository repo, SalonRepository salons, UserRepository users,
                                BookingRepository bookings, BillingService billing, SecretBox box, StripeClient stripe,
                                AccessRules access, @Lazy CatalogService catalog,
                                org.springframework.beans.factory.ObjectProvider<com.vela.home.PackagePurchaseService> packagePurchases) {
        this.packagePurchases = packagePurchases;
        this.repo = repo;
        this.salons = salons;
        this.users = users;
        this.bookings = bookings;
        this.billing = billing;
        this.box = box;
        this.stripe = stripe;
        this.access = access;
        this.catalog = catalog;
    }

    // ------------------------------------------------------------------ admin settings

    StudioPaymentSettings settings(Long salonId) {
        return repo.findById(salonId).orElseGet(() -> StudioPaymentSettings.builder().salonId(salonId)
                .bookingMode(StudioPaymentSettings.Mode.NONE).depositType(StudioPaymentSettings.DepositType.FIXED).build());
    }

    String key(Long salonId) {
        return salonId == null ? "" : repo.findById(salonId).map(s -> box.decrypt(s.getSecretKey())).orElse("");
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> all() {
        return salons.findAll().stream().map(s -> view(s, settings(s.getSalonId()))).toList();
    }

    Map<String, Object> view(Salon salon, StudioPaymentSettings s) {
        String sk = box.decrypt(s.getSecretKey());
        String wh = box.decrypt(s.getWebhookSecret());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("salonId", salon.getSalonId());
        m.put("salonName", salon.getName());
        m.put("salonType", salon.getSalonType());
        m.put("publishableKey", s.getPublishableKey());
        m.put("hasSecretKey", !sk.isEmpty());
        m.put("secretKeyHint", SecretBox.hint(sk));
        m.put("hasWebhookSecret", !wh.isEmpty());
        m.put("webhookSecretHint", SecretBox.hint(wh));
        m.put("mode", StripeClient.mode(sk));
        m.put("bookingMode", s.getBookingMode() == null ? StudioPaymentSettings.Mode.NONE : s.getBookingMode());
        m.put("depositType", s.getDepositType() == null ? StudioPaymentSettings.DepositType.FIXED : s.getDepositType());
        m.put("depositValue", s.getDepositValue());
        m.put("allowCash", !Boolean.FALSE.equals(s.getAllowCash()));
        m.put("webhookUrl", billing.webhookUrl("/api/v1/public/stripe/studio/" + salon.getSalonId()));
        m.put("webhookEvents", List.of("checkout.session.completed", "checkout.session.expired",
                "customer.subscription.created", "customer.subscription.updated", "customer.subscription.deleted",
                "invoice.paid", "invoice.payment_failed"));
        m.put("updatedAt", s.getUpdatedAt());
        return m;
    }

    public record StudioRequest(String publishableKey, String secretKey, String webhookSecret, Boolean clearSecretKey,
                                Boolean clearWebhookSecret, StudioPaymentSettings.Mode bookingMode,
                                StudioPaymentSettings.DepositType depositType, Double depositValue, Boolean allowCash) {
    }

    @Transactional
    public Map<String, Object> update(Long salonId, StudioRequest r) {
        Salon salon = salons.findById(salonId).orElseThrow(() -> new IllegalArgumentException("Studio not found"));
        StudioPaymentSettings s = settings(salonId);
        s.setPublishableKey(billing.applyKeys(r.publishableKey(), r.secretKey(), r.webhookSecret(), r.clearSecretKey(),
                r.clearWebhookSecret(), s.getPublishableKey(), s::setPublishableKey, s::setSecretKey, s::setWebhookSecret,
                box.decrypt(s.getSecretKey())));
        if (r.bookingMode() != null) s.setBookingMode(r.bookingMode());
        if (r.depositType() != null) s.setDepositType(r.depositType());
        if (r.depositValue() != null) s.setDepositValue(r.depositValue());
        if (r.allowCash() != null) s.setAllowCash(r.allowCash());
        StudioPaymentSettings.Mode mode = s.getBookingMode() == null ? StudioPaymentSettings.Mode.NONE : s.getBookingMode();
        if (mode != StudioPaymentSettings.Mode.NONE && box.decrypt(s.getSecretKey()).isEmpty()) {
            throw new IllegalArgumentException("Add this studio's Stripe secret key before asking clients to pay.");
        }
        if (mode == StudioPaymentSettings.Mode.DEPOSIT) {
            Double v = s.getDepositValue();
            if (v == null || v <= 0) throw new IllegalArgumentException("Enter the deposit amount.");
            if (s.getDepositType() == StudioPaymentSettings.DepositType.PERCENT && v > 100) {
                throw new IllegalArgumentException("A percent deposit can't be more than 100%.");
            }
        }
        return view(salon, repo.save(s));
    }

    public Map<String, Object> test(Long salonId) {
        return billing.testKey(key(salonId));
    }

    // ------------------------------------------------------------------ booking payments

    /** What the client pays when booking this price at this studio (0 = nothing). */
    @Transactional(readOnly = true)
    public double amountFor(Long salonId, double price) {
        if (salonId == null) return 0;
        StudioPaymentSettings s = repo.findById(salonId).orElse(null);
        if (s == null || s.getBookingMode() == null || s.getBookingMode() == StudioPaymentSettings.Mode.NONE) return 0;
        if (box.decrypt(s.getSecretKey()).isEmpty()) return 0;
        double amount = switch (s.getBookingMode()) {
            case FULL -> price;
            case DEPOSIT -> s.getDepositType() == StudioPaymentSettings.DepositType.PERCENT
                    ? price * Objects.requireNonNullElse(s.getDepositValue(), 0.0) / 100.0
                    : Math.min(price, Objects.requireNonNullElse(s.getDepositValue(), 0.0));
            default -> 0;
        };
        amount = Math.round(amount * 100) / 100.0;
        return amount >= 0.5 ? amount : 0; // Stripe's minimum charge is $0.50
    }

    /** Whether clients may pay cash at this studio instead of paying online (default yes). */
    @Transactional(readOnly = true)
    public boolean cashAllowed(Long salonId) {
        if (salonId == null) return true;
        return repo.findById(salonId).map(s -> !Boolean.FALSE.equals(s.getAllowCash())).orElse(true);
    }

    public boolean isDeposit(Long salonId) {
        return salonId != null && repo.findById(salonId).map(s -> s.getBookingMode() == StudioPaymentSettings.Mode.DEPOSIT).orElse(false);
    }

    /** Creates the studio's Stripe Checkout for a booking that is waiting for payment; returns the payment link. */
    public Map<String, Object> startCheckout(Booking b) {
        String key = key(b.getSalonId());
        long cents = Math.round(Objects.requireNonNullElse(b.getAmountDue(), 0.0) * 100);
        if (key.isEmpty() || cents < 50) throw new IllegalArgumentException("This studio isn't taking payments right now.");
        Map<String, String> f = StripeClient.form();
        f.put("mode", "payment");
        f.put("line_items[0][quantity]", "1");
        f.put("line_items[0][price_data][currency]", Objects.requireNonNullElse(billing.settings().getCurrency(), "usd"));
        f.put("line_items[0][price_data][unit_amount]", String.valueOf(cents));
        f.put("line_items[0][price_data][product_data][name]", (isDeposit(b.getSalonId()) ? "Deposit: " : "") + b.getServiceName());
        f.put("line_items[0][price_data][product_data][description]",
                Objects.requireNonNullElse(b.getSalonName(), "Vela Muse") + " · " + b.getBookingDate() + " " + b.getStartTime());
        f.put("success_url", billing.web() + "/payment/return?kind=booking&ref=" + b.getId() + "&session_id={CHECKOUT_SESSION_ID}");
        f.put("cancel_url", billing.web() + "/app/bookings?payment=canceled");
        f.put("client_reference_id", b.getId());
        f.put("metadata[booking_id]", b.getId());
        f.put("payment_intent_data[metadata][booking_id]", b.getId());
        f.put("expires_at", String.valueOf(Instant.now().getEpochSecond() + 30 * 60 + 30));
        if (b.getClientUserId() != null) {
            users.findById(b.getClientUserId()).map(User::getEmail).filter(e -> e != null && e.contains("@"))
                    .ifPresent(e -> f.put("customer_email", e));
        }
        JsonNode session = stripe.post(key, "/v1/checkout/sessions", f);
        b.setPaymentSessionId(session.path("id").asText());
        b.setPaymentExpiresAt(LocalDateTime.now().plusMinutes(HOLD_MINUTES));
        bookings.save(b);
        return payment(b, session.path("url").asText());
    }

    static Map<String, Object> payment(Booking b, String url) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("required", true);
        m.put("url", url);
        m.put("amount", b.getAmountDue());
        m.put("expiresAt", b.getPaymentExpiresAt());
        return m;
    }

    /** "Pay now" again for a booking still waiting for payment (the same link while it's open). */
    @Transactional
    public Map<String, Object> resume(String bookingId) {
        Booking b = bookings.findById(bookingId).orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        var p = access.current();
        if (!Objects.equals(b.getClientUserId(), p.getUserId()) && !AccessRules.isAdmin(p)) {
            throw new org.springframework.security.access.AccessDeniedException("This isn't your booking");
        }
        if (!"PENDING".equals(b.getPaymentStatus())) throw new IllegalArgumentException("This booking has nothing left to pay.");
        if (b.getPaymentSessionId() != null) {
            JsonNode s = stripe.get(key(b.getSalonId()), "/v1/checkout/sessions/" + b.getPaymentSessionId());
            if ("paid".equals(s.path("payment_status").asText())) {
                markPaid(b);
                return Map.of("required", false, "paid", true);
            }
            if ("open".equals(s.path("status").asText())) return payment(b, s.path("url").asText());
        }
        return startCheckout(b);
    }

    /** After Stripe Checkout (and as a fallback when webhooks can't reach the server). */
    @Transactional
    public Map<String, Object> verify(String bookingId, String sessionId) {
        Booking b = bookings.findById(bookingId == null ? "" : bookingId).orElseThrow(() -> new IllegalArgumentException("Booking not found"));
        if (sessionId == null || !sessionId.equals(b.getPaymentSessionId())) throw new IllegalArgumentException("Unknown payment.");
        if ("PAID".equals(b.getPaymentStatus())) return result(b);
        JsonNode s = stripe.get(key(b.getSalonId()), "/v1/checkout/sessions/" + sessionId);
        if ("paid".equals(s.path("payment_status").asText()) && b.getId().equals(s.path("metadata").path("booking_id").asText())) {
            markPaid(b);
        }
        return result(b);
    }

    Map<String, Object> result(Booking b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("bookingId", b.getId());
        m.put("paymentStatus", b.getPaymentStatus());
        m.put("paid", "PAID".equals(b.getPaymentStatus()));
        m.put("amount", b.getAmountDue());
        m.put("serviceName", b.getServiceName());
        m.put("salonName", b.getSalonName());
        m.put("date", b.getBookingDate());
        m.put("startTime", b.getStartTime());
        return m;
    }

    void markPaid(Booking b) {
        if ("PAID".equals(b.getPaymentStatus())) return;
        if (b.getStatus() == Booking.Status.CANCELLED) {
            // Paid after the hold ran out: keep the record so the studio can refund or rebook.
            log.warn("Booking {} was paid after its hold expired", b.getId());
        }
        b.setPaymentStatus("PAID");
        b.setPaymentMethod("CARD");
        b.setPaidAmount(b.getAmountDue());
        b.setPaidAt(LocalDateTime.now());
        bookings.save(b);
        if (b.getStatus() != Booking.Status.CANCELLED) catalog.announceBooking(b);
    }

    /** Studio webhook: payment finished or the checkout expired. */
    @Transactional
    public void webhook(Long salonId, String payload, String signature) {
        String secret = repo.findById(salonId).map(s -> box.decrypt(s.getWebhookSecret())).orElse("");
        if (!StripeClient.validSignature(payload, signature, secret)) throw new IllegalArgumentException("Invalid signature");
        JsonNode event = tools.jackson.databind.json.JsonMapper.builder().build().readTree(payload);
        JsonNode obj = event.path("data").path("object");
        // A prepaid package sold by this studio.
        com.vela.home.PackagePurchaseService pp = packagePurchases.getIfAvailable();
        if (pp != null && pp.handleStripeEvent(event, salonId)) return;
        String subId = BillingService.subscriptionIdOf(event);
        if (!subId.isEmpty()) {
            // A client membership sold by this studio.
            try {
                billing.syncSubscription(subId, key(salonId), salonId);
            } catch (StripeException e) {
                log.warn("Could not sync studio membership from webhook: {}", e.getMessage());
            }
            return;
        }
        String bookingId = obj.path("metadata").path("booking_id").asText("");
        if (bookingId.isEmpty()) return;
        bookings.findById(bookingId).filter(b -> Objects.equals(b.getSalonId(), salonId)).ifPresent(b -> {
            switch (event.path("type").asText()) {
                case "checkout.session.completed" -> {
                    if ("paid".equals(obj.path("payment_status").asText())) markPaid(b);
                }
                case "checkout.session.expired" -> expire(b);
                default -> {
                }
            }
        });
    }

    void expire(Booking b) {
        if (!"PENDING".equals(b.getPaymentStatus())) return;
        b.setPaymentStatus("EXPIRED");
        b.setStatus(Booking.Status.CANCELLED);
        b.setCancelledAt(LocalDateTime.now());
        bookings.save(b);
    }

    /** Frees the time of bookings that were never paid. */
    @Scheduled(initialDelayString = "${vela.payments.expiry-initial-ms:60000}", fixedDelayString = "${vela.payments.expiry-every-ms:120000}")
    @Transactional
    public void expireUnpaid() {
        for (Booking b : bookings.findByPaymentStatusAndPaymentExpiresAtBefore("PENDING", LocalDateTime.now())) {
            try {
                if (b.getPaymentSessionId() != null && !key(b.getSalonId()).isEmpty()) {
                    JsonNode s = stripe.get(key(b.getSalonId()), "/v1/checkout/sessions/" + b.getPaymentSessionId());
                    if ("paid".equals(s.path("payment_status").asText())) {
                        markPaid(b);
                        continue;
                    }
                }
            } catch (StripeException e) {
                log.warn("Could not check an unpaid booking with Stripe: {}", e.getMessage());
            }
            expire(b);
        }
    }
}
