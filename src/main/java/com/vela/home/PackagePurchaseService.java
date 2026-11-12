package com.vela.home;

import com.vela.billing.BillingService;
import com.vela.billing.StripeClient;
import com.vela.catalog.ServiceOffering;
import com.vela.catalog.ServiceOfferingRepository;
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
 * Prepaid packages: buying (Stripe Checkout into the selling studio's account, or the platform's for packages
 * offered everywhere), staff giving one (paid at the desk), and using or returning visits when booking.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PackagePurchaseService {

    private final PackagePurchaseRepository purchases;
    private final ServicePackageRepository packages;
    private final ServiceOfferingRepository services;
    private final UserRepository users;
    private final HomeContentService home;
    private final BillingService billing;
    private final StripeClient stripe;
    private final Notifier notifier;
    private final AccessRules access;

    // ------------------------------------------------------------------ buying

    @Transactional
    public Map<String, Object> buy(Long packageId) {
        UserPrincipal p = access.current();
        if (p.getActiveRole() != Role.ROLE_CLIENT) throw new AccessDeniedException("Packages are for clients.");
        ServicePackage pkg = packages.findById(packageId).filter(x -> Boolean.TRUE.equals(x.getActive()))
                .orElseThrow(() -> new IllegalArgumentException("That package isn't available."));
        if (pkg.getKind() != ServicePackage.Kind.PREPAID) throw new IllegalArgumentException("This package is booked as one visit. Choose a time instead.");
        String key = billing.sellerKey(pkg.getSalonId());
        if (key.isEmpty()) {
            throw new IllegalArgumentException("This package can't be bought online yet. Ask the studio and they can add it for you.");
        }
        PackagePurchase pp = purchases.save(PackagePurchase.builder().packageId(pkg.getId()).packageName(pkg.getName())
                .clientUserId(p.getUserId()).salonId(pkg.getSalonId()).status(PackagePurchase.Status.PENDING)
                .credits(creditsFor(pkg)).manual(false).build());
        long cents = Math.round(pkg.getPrice() * 100);
        Map<String, String> f = StripeClient.form();
        f.put("mode", "payment");
        f.put("line_items[0][quantity]", "1");
        f.put("line_items[0][price_data][currency]", billing.currency());
        f.put("line_items[0][price_data][unit_amount]", String.valueOf(cents));
        f.put("line_items[0][price_data][product_data][name]", "Package: " + pkg.getName());
        f.put("line_items[0][price_data][product_data][description]", visitsText(pkg));
        f.put("success_url", billing.webAddress() + "/payment/return?kind=package&ref=" + pp.getId() + "&session_id={CHECKOUT_SESSION_ID}");
        f.put("cancel_url", billing.webAddress() + "/app/home?package=canceled");
        f.put("client_reference_id", "pkg-" + pp.getId());
        f.put("metadata[package_purchase_id]", String.valueOf(pp.getId()));
        f.put("payment_intent_data[metadata][package_purchase_id]", String.valueOf(pp.getId()));
        f.put("expires_at", String.valueOf(Instant.now().getEpochSecond() + 60 * 60));
        users.findById(p.getUserId()).map(User::getEmail).filter(e -> e != null && e.contains("@")).ifPresent(e -> f.put("customer_email", e));
        JsonNode session = stripe.post(key, "/v1/checkout/sessions", f);
        pp.setStripeSessionId(session.path("id").asText());
        purchases.save(pp);
        return Map.of("url", session.path("url").asText(), "purchaseId", pp.getId());
    }

    /** After Stripe Checkout (the return page): reads the session from Stripe and activates the package. */
    @Transactional
    public Map<String, Object> verify(String ref, String sessionId) {
        Long id;
        try {
            id = Long.valueOf(Objects.requireNonNull(ref).trim());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Unknown package payment.");
        }
        PackagePurchase pp = purchases.findById(id).orElseThrow(() -> new IllegalArgumentException("Unknown package payment."));
        if (sessionId == null || !sessionId.equals(pp.getStripeSessionId())) throw new IllegalArgumentException("Unknown package payment.");
        if (pp.getStatus() == PackagePurchase.Status.PENDING) {
            JsonNode s = stripe.get(billing.sellerKey(pp.getSalonId()), "/v1/checkout/sessions/" + sessionId);
            if ("paid".equals(s.path("payment_status").asText())
                    && String.valueOf(pp.getId()).equals(s.path("metadata").path("package_purchase_id").asText())) {
                activate(pp, s.path("amount_total").asLong(0) / 100.0);
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("purchaseId", pp.getId());
        m.put("packageName", pp.getPackageName());
        m.put("status", pp.getStatus());
        m.put("active", pp.getStatus() == PackagePurchase.Status.ACTIVE);
        m.put("amount", pp.getAmountPaid());
        return m;
    }

    /**
     * A Stripe webhook event about a package payment. salonId = the studio whose webhook received it (null = platform).
     * Returns true when the event was about a package (handled here), false otherwise.
     */
    @Transactional
    public boolean handleStripeEvent(JsonNode event, Long salonId) {
        JsonNode obj = event.path("data").path("object");
        String ref = obj.path("metadata").path("package_purchase_id").asText("");
        if (ref.isEmpty()) return false;
        String type = event.path("type").asText();
        PackagePurchase pp;
        try {
            pp = purchases.findById(Long.valueOf(ref)).orElse(null);
        } catch (NumberFormatException e) {
            return true;
        }
        if (pp == null || !Objects.equals(pp.getSalonId(), salonId)) return true;
        if (("checkout.session.completed".equals(type) || "checkout.session.async_payment_succeeded".equals(type))
                && "paid".equals(obj.path("payment_status").asText()) && pp.getStatus() == PackagePurchase.Status.PENDING) {
            activate(pp, obj.path("amount_total").asLong(0) / 100.0);
        } else if ("checkout.session.expired".equals(type) && pp.getStatus() == PackagePurchase.Status.PENDING) {
            pp.setStatus(PackagePurchase.Status.CANCELED);
            purchases.save(pp);
        }
        return true;
    }

    void activate(PackagePurchase pp, double amount) {
        ServicePackage pkg = packages.findById(pp.getPackageId()).orElse(null);
        pp.setStatus(PackagePurchase.Status.ACTIVE);
        pp.setPaidAt(LocalDateTime.now());
        pp.setAmountPaid(amount > 0 ? amount : (pkg != null ? pkg.getPrice() : null));
        if (pkg != null && pkg.getValidDays() != null) pp.setExpiresAt(LocalDateTime.now().plusDays(pkg.getValidDays()));
        purchases.save(pp);
        notifier.inbox(pp.getClientUserId(), "BOOKING", "Package ready",
                pp.getPackageName() + " is yours. Book a visit and choose \"Use my package\" at checkout.", "book");
    }

    // ------------------------------------------------------------------ given by staff (paid at the desk)

    public record GrantInput(Long userId, String note) {
    }

    @Transactional
    public Map<String, Object> grant(Long packageId, GrantInput in) {
        ServicePackage pkg = packages.findById(packageId).orElseThrow(() -> new IllegalArgumentException("Package not found"));
        home.requireCanManage(pkg.getSalonId());
        if (pkg.getKind() != ServicePackage.Kind.PREPAID) throw new IllegalArgumentException("Only prepaid packages can be given.");
        if (in == null || in.userId() == null) throw new IllegalArgumentException("Choose the client.");
        User u = users.findById(in.userId()).orElseThrow(() -> new IllegalArgumentException("Client not found"));
        PackagePurchase pp = purchases.save(PackagePurchase.builder().packageId(pkg.getId()).packageName(pkg.getName())
                .clientUserId(u.getUserId()).salonId(pkg.getSalonId()).status(PackagePurchase.Status.PENDING)
                .credits(creditsFor(pkg)).manual(true)
                .note(in.note() == null || in.note().isBlank() ? null : in.note().trim().substring(0, Math.min(300, in.note().trim().length())))
                .build());
        activate(pp, pkg.getPrice());
        return view(pp);
    }

    /** Who has a package (for the studio's manager or an admin). */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> holders(Long packageId) {
        ServicePackage pkg = packages.findById(packageId).orElseThrow(() -> new IllegalArgumentException("Package not found"));
        UserPrincipal p = access.current();
        if (!AccessRules.isAdmin(p) && !Objects.equals(pkg.getSalonId(), p.getSalonId())) home.requireCanManage(pkg.getSalonId());
        return purchases.findByPackageIdOrderByIdDesc(packageId).stream()
                .filter(x -> x.getStatus() != PackagePurchase.Status.PENDING && x.getStatus() != PackagePurchase.Status.CANCELED)
                .map(x -> {
                    Map<String, Object> m = view(x);
                    m.put("clientName", users.findById(x.getClientUserId()).map(User::getFullName).orElse("Client"));
                    return m;
                }).toList();
    }

    // ------------------------------------------------------------------ the client's packages

    @Transactional
    public List<Map<String, Object>> mine() {
        UserPrincipal p = access.current();
        return purchases.findByClientUserIdOrderByIdDesc(p.getUserId()).stream()
                .filter(x -> x.getStatus() != PackagePurchase.Status.PENDING && x.getStatus() != PackagePurchase.Status.CANCELED)
                .map(x -> {
                    refreshStatus(x);
                    return view(x);
                }).toList();
    }

    /** Uses one visit of a prepaid package for a booking. Returns the package name. */
    @Transactional
    public String useCredit(Long purchaseId, Long clientUserId, Long serviceId, Long salonId) {
        PackagePurchase pp = purchases.findById(purchaseId).orElseThrow(() -> new IllegalArgumentException("Package not found"));
        if (!Objects.equals(pp.getClientUserId(), clientUserId)) throw new AccessDeniedException("This isn't your package");
        refreshStatus(pp);
        if (pp.getStatus() == PackagePurchase.Status.EXPIRED) throw new IllegalArgumentException("This package has expired.");
        if (pp.getStatus() != PackagePurchase.Status.ACTIVE) throw new IllegalArgumentException("This package has no visits left.");
        if (pp.getSalonId() != null && !pp.getSalonId().equals(salonId)) throw new IllegalArgumentException("This package is for another studio.");
        Map<Long, int[]> credits = parseCredits(pp.getCredits());
        int[] c = credits.get(serviceId);
        if (c == null) throw new IllegalArgumentException("This package doesn't include that service.");
        if (c[0] <= 0) throw new IllegalArgumentException("No visits of that service are left in this package.");
        c[0]--;
        pp.setCredits(formatCredits(credits));
        if (credits.values().stream().allMatch(x -> x[0] <= 0)) pp.setStatus(PackagePurchase.Status.USED_UP);
        purchases.save(pp);
        return pp.getPackageName();
    }

    /** A prepaid visit moved to a new time: the same visit carries over (checks the package can still be used there). */
    @Transactional(readOnly = true)
    public String checkMovedVisit(Long purchaseId, Long clientUserId, Long serviceId, Long salonId) {
        PackagePurchase pp = purchases.findById(purchaseId).orElseThrow(() -> new IllegalArgumentException("Package not found"));
        if (!Objects.equals(pp.getClientUserId(), clientUserId)) throw new AccessDeniedException("This isn't your package");
        if (pp.getExpiresAt() != null && pp.getExpiresAt().isBefore(LocalDateTime.now())) throw new IllegalArgumentException("This package has expired.");
        if (pp.getSalonId() != null && !pp.getSalonId().equals(salonId)) throw new IllegalArgumentException("This package is for another studio.");
        if (!parseCredits(pp.getCredits()).containsKey(serviceId)) throw new IllegalArgumentException("This package doesn't include that service.");
        return pp.getPackageName();
    }

    /** A booking that used a visit was cancelled: give the visit back. */
    @Transactional
    public void restoreCredit(Long purchaseId, Long serviceId) {
        purchases.findById(purchaseId).ifPresent(pp -> {
            Map<Long, int[]> credits = parseCredits(pp.getCredits());
            int[] c = credits.get(serviceId);
            if (c == null || c[0] >= c[1]) return;
            c[0]++;
            pp.setCredits(formatCredits(credits));
            if (pp.getStatus() == PackagePurchase.Status.USED_UP) pp.setStatus(PackagePurchase.Status.ACTIVE);
            refreshStatus(pp);
            purchases.save(pp);
        });
    }

    void refreshStatus(PackagePurchase pp) {
        if (pp.getStatus() == PackagePurchase.Status.ACTIVE && pp.getExpiresAt() != null && pp.getExpiresAt().isBefore(LocalDateTime.now())) {
            pp.setStatus(PackagePurchase.Status.EXPIRED);
            purchases.save(pp);
        }
    }

    Map<String, Object> view(PackagePurchase pp) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", pp.getId());
        m.put("packageId", pp.getPackageId());
        m.put("packageName", pp.getPackageName());
        m.put("salonId", pp.getSalonId());
        m.put("salonName", pp.getSalonId() == null ? null : home.salonNames().get(pp.getSalonId()));
        m.put("status", pp.getStatus());
        m.put("manual", Boolean.TRUE.equals(pp.getManual()));
        m.put("amountPaid", pp.getAmountPaid());
        m.put("paidAt", pp.getPaidAt());
        m.put("expiresAt", pp.getExpiresAt());
        List<Map<String, Object>> credits = new ArrayList<>();
        int left = 0;
        int total = 0;
        for (Map.Entry<Long, int[]> e : parseCredits(pp.getCredits()).entrySet()) {
            ServiceOffering s = services.findById(e.getKey()).orElse(null);
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("serviceId", e.getKey());
            c.put("serviceName", s == null ? "Service" : s.getName());
            c.put("left", e.getValue()[0]);
            c.put("total", e.getValue()[1]);
            credits.add(c);
            left += e.getValue()[0];
            total += e.getValue()[1];
        }
        m.put("credits", credits);
        m.put("visitsLeft", left);
        m.put("visitsTotal", total);
        return m;
    }

    // ------------------------------------------------------------------ helpers

    static String creditsFor(ServicePackage pkg) {
        StringJoiner j = new StringJoiner(",");
        HomeContentService.parseItems(pkg.getItems()).forEach((k, v) -> j.add(k + ":" + v + ":" + v));
        return j.toString();
    }

    String visitsText(ServicePackage pkg) {
        StringJoiner j = new StringJoiner(", ");
        HomeContentService.parseItems(pkg.getItems()).forEach((k, v) ->
                j.add(v + " × " + services.findById(k).map(ServiceOffering::getName).orElse("service")));
        return j + (pkg.getValidDays() != null ? " · use within " + pkg.getValidDays() + " days" : "");
    }

    static Map<Long, int[]> parseCredits(String s) {
        Map<Long, int[]> out = new LinkedHashMap<>();
        if (s == null || s.isBlank()) return out;
        for (String part : s.split(",")) {
            String[] x = part.trim().split(":");
            try {
                int total = Integer.parseInt(x[2].trim());
                out.put(Long.valueOf(x[0].trim()), new int[]{Integer.parseInt(x[1].trim()), total});
            } catch (RuntimeException ignored) {
                // skip a damaged entry
            }
        }
        return out;
    }

    static String formatCredits(Map<Long, int[]> credits) {
        StringJoiner j = new StringJoiner(",");
        credits.forEach((k, v) -> j.add(k + ":" + v[0] + ":" + v[1]));
        return j.toString();
    }
}
