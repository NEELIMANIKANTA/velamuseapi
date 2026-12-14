package com.vela.billing;

import com.vela.model.response.ApiResponse;
import com.vela.security.AccessRules;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Plans, subscriptions and payment settings. Admin screens set everything; people see "Your plan". */
@RestController
@RequestMapping("/api/v1/billing")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class BillingController {

    private final BillingService billing;
    private final StudioPaymentService studios;
    private final AccessRules access;

    private static <T> ResponseEntity<ApiResponse<T>> ok(T data, String msg) {
        return ResponseEntity.ok(ApiResponse.ok(data, msg));
    }

    // ---------------------------------------------------------------- everyone signed in

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<Map<String, Object>>> me() {
        return ok(billing.me(), "Your plan");
    }

    @GetMapping("/plans")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> plans(@RequestParam(value = "all", defaultValue = "false") boolean all) {
        if (all && !AccessRules.isAdmin(access.current())) throw new AccessDeniedException("Admins only");
        return ok(billing.plans(all), "Plans");
    }

    @PostMapping("/checkout")
    public ResponseEntity<ApiResponse<Map<String, Object>>> checkout(@RequestBody BillingService.CheckoutRequest r) {
        return ok(billing.checkout(r), "Checkout started");
    }

    public record PortalRequest(Long salonId) {
    }

    @PostMapping("/portal")
    public ResponseEntity<ApiResponse<Map<String, Object>>> portal(@RequestBody(required = false) PortalRequest r) {
        return ok(billing.portal(r == null ? null : r.salonId()), "Billing page");
    }

    /** What a client pays when booking this service at this studio (shown before they confirm). */
    @GetMapping("/booking-preview")
    public ResponseEntity<ApiResponse<Map<String, Object>>> bookingPreview(@RequestParam("salonId") Long salonId,
                                                                          @RequestParam("price") double price) {
        BillingService.Perks perks = billing.perksFor(access.current().getUserId(), salonId);
        double memberPrice = perks.discountPercent() > 0 ? Math.round(price * (100 - perks.discountPercent())) / 100.0 : price;
        double amount = perks.waiveDeposit() ? 0 : studios.amountFor(salonId, memberPrice);
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("amount", amount);
        m.put("required", amount > 0);
        m.put("deposit", amount > 0 && studios.isDeposit(salonId));
        m.put("cashAllowed", amount > 0 && studios.cashAllowed(salonId));
        m.put("listPrice", price);
        m.put("memberPrice", memberPrice);
        m.put("discountPercent", perks.discountPercent());
        m.put("depositWaived", perks.waiveDeposit() && studios.amountFor(salonId, memberPrice) > 0);
        m.put("memberships", perks.memberships());
        return ok(m, "Payment preview");
    }

    /** The signed-in client's membership perks at a studio. */
    @GetMapping("/member-perks")
    public ResponseEntity<ApiResponse<BillingService.Perks>> memberPerks(@RequestParam(value = "salonId", required = false) Long salonId) {
        return ok(billing.perksFor(access.current().getUserId(), salonId), "Member perks");
    }

    /** A studio's client memberships, for its manager (or an admin). */
    @GetMapping("/studio-plans")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> studioPlans(@RequestParam("salonId") Long salonId) {
        return ok(billing.studioPlans(salonId), "Studio memberships");
    }

    public record MembershipPortalRequest(Long salonId) {
    }

    /** Stripe's billing page for one of the client's memberships. */
    @PostMapping("/portal/membership")
    public ResponseEntity<ApiResponse<Map<String, Object>>> membershipPortal(@RequestBody(required = false) MembershipPortalRequest r) {
        return ok(billing.membershipPortal(r == null ? null : r.salonId()), "Billing page");
    }

    /** "Pay now" for a booking still waiting for payment. */
    @PostMapping("/bookings/{id}/pay")
    public ResponseEntity<ApiResponse<Map<String, Object>>> pay(@PathVariable("id") String id) {
        return ok(studios.resume(id), "Payment");
    }

    // ---------------------------------------------------------------- admin

    @GetMapping("/settings")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> settings() {
        return ok(billing.settingsView(), "Payment settings");
    }

    @PutMapping("/settings")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateSettings(@RequestBody BillingService.SettingsRequest r) {
        return ok(billing.updateSettings(r), "Payment settings saved");
    }

    @PostMapping("/settings/test")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> testSettings() {
        return ok(billing.testPlatform(), "Stripe check");
    }

    @GetMapping("/studios")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> studios() {
        return ok(studios.all(), "Studio payments");
    }

    @PutMapping("/studios/{salonId}")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updateStudio(@PathVariable("salonId") Long salonId,
                                                                        @RequestBody StudioPaymentService.StudioRequest r) {
        return ok(studios.update(salonId, r), "Studio payments saved");
    }

    @PostMapping("/studios/{salonId}/test")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> testStudio(@PathVariable("salonId") Long salonId) {
        return ok(studios.test(salonId), "Stripe check");
    }

    @PostMapping("/plans")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_MEMBERSHIPS_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createPlan(@RequestBody BillingService.PlanRequest r) {
        return ok(billing.savePlan(null, r), "Plan created");
    }

    @PutMapping("/plans/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_MEMBERSHIPS_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> updatePlan(@PathVariable("id") Long id, @RequestBody BillingService.PlanRequest r) {
        return ok(billing.savePlan(id, r), "Plan saved");
    }

    @DeleteMapping("/plans/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PERM_MEMBERSHIPS_MANAGE')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> deletePlan(@PathVariable("id") Long id) {
        return ok(billing.deletePlan(id), "Plan removed");
    }

    @GetMapping("/subscriptions")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> subscriptions() {
        return ok(billing.allSubscriptions(), "Subscriptions");
    }

    @PostMapping("/subscriptions/grant")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> grant(@RequestBody BillingService.ManualRequest r) {
        return ok(billing.grant(r), "Plan given");
    }

    @PostMapping("/subscriptions/{id}/end")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<Map<String, Object>>> end(@PathVariable("id") Long id) {
        return ok(billing.end(id), "Plan ended");
    }

    @GetMapping("/salons")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> salons() {
        return ok(billing.salonsBrief(), "Salons");
    }
}
