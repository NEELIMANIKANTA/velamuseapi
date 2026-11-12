package com.vela.billing;

import com.vela.model.response.ApiResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Subscriptions are required and this person's plan doesn't cover what they tried. Sent as HTTP 402. */
public class PlanRequiredException extends RuntimeException {

    public PlanRequiredException(String message) {
        super(message);
    }

    /** Runs before the general handler so the apps get 402 and can show "Your plan". */
    @RestControllerAdvice
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public static class Handler {
        @ExceptionHandler(PlanRequiredException.class)
        public ResponseEntity<ApiResponse<String>> handle(PlanRequiredException e) {
            return ResponseEntity.status(HttpStatus.PAYMENT_REQUIRED).body(ApiResponse.error(e.getMessage()));
        }

        @ExceptionHandler(StripeClient.StripeException.class)
        public ResponseEntity<ApiResponse<String>> stripe(StripeClient.StripeException e) {
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(ApiResponse.error("Stripe: " + e.getMessage()));
        }
    }
}
