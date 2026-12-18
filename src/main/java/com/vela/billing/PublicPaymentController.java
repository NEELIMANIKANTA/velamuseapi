package com.vela.billing;

import com.vela.model.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * No sign-in needed: Stripe webhooks (checked by signature) and the payment return page (checked by
 * asking Stripe about the session, so it can't be faked). The phone apps finish payment in a browser,
 * where the person may not be signed in.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/public")
@RequiredArgsConstructor
public class PublicPaymentController {

    private final BillingService billing;
    private final StudioPaymentService studios;
    private final com.vela.home.PackagePurchaseService packagePurchases;
    private final com.vela.market.MarketPayments marketPayments;

    public record VerifyRequest(String kind, String sessionId, String ref) {
    }

    @PostMapping("/payments/verify")
    public ResponseEntity<ApiResponse<Map<String, Object>>> verify(@RequestBody VerifyRequest r) {
        Map<String, Object> out = "booking".equals(r.kind())
                ? studios.verify(r.ref(), r.sessionId())
                : "package".equals(r.kind())
                ? packagePurchases.verify(r.ref(), r.sessionId())
                : "course".equals(r.kind())
                ? marketPayments.verify(r.ref(), r.sessionId())
                : billing.verifySubscriptionCheckout(r.sessionId(), r.ref());
        return ResponseEntity.ok(ApiResponse.ok(out, "Payment checked"));
    }

    @PostMapping("/stripe/platform")
    public ResponseEntity<String> platform(@RequestBody String payload,
                                           @RequestHeader(value = "Stripe-Signature", required = false) String sig) {
        try {
            billing.platformWebhook(payload, sig);
            return ResponseEntity.ok("ok");
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body("invalid");
        }
    }

    @PostMapping("/stripe/studio/{salonId}")
    public ResponseEntity<String> studio(@PathVariable("salonId") Long salonId, @RequestBody String payload,
                                         @RequestHeader(value = "Stripe-Signature", required = false) String sig) {
        try {
            studios.webhook(salonId, payload, sig);
            return ResponseEntity.ok("ok");
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body("invalid");
        }
    }
}
