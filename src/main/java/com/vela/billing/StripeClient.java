package com.vela.billing;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.StringJoiner;

/**
 * Minimal Stripe REST client. Every call takes the API key to use, because each studio has its own
 * Stripe account and the platform (subscriptions) has another. Pinned to one API version.
 */
@Slf4j
@Component
public class StripeClient {

    static final String API_VERSION = "2024-06-20";
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final JsonMapper json = JsonMapper.builder().build();
    private final String base;

    public StripeClient(@Value("${vela.stripe.api-base:https://api.stripe.com}") String base) {
        this.base = base;
    }

    /** A Stripe error, with Stripe's own message (safe to show to an admin). */
    public static class StripeException extends RuntimeException {
        public final int status;

        StripeException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    public JsonNode get(String key, String path) {
        return send(key, HttpRequest.newBuilder(URI.create(base + path)).GET());
    }

    public JsonNode post(String key, String path, Map<String, String> form) {
        return send(key, HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(encode(form))));
    }

    private JsonNode send(String key, HttpRequest.Builder b) {
        if (key == null || key.isBlank()) throw new StripeException(400, "No Stripe secret key is set.");
        try {
            HttpResponse<String> res = http.send(b.timeout(Duration.ofSeconds(30))
                    .header("Authorization", "Bearer " + key.trim())
                    .header("Stripe-Version", API_VERSION)
                    .build(), HttpResponse.BodyHandlers.ofString());
            JsonNode node = json.readTree(res.body());
            if (res.statusCode() / 100 != 2) {
                String msg = node.path("error").path("message").asText("Stripe returned HTTP " + res.statusCode());
                throw new StripeException(res.statusCode(), msg);
            }
            return node;
        } catch (StripeException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StripeException(503, "Stripe did not respond.");
        } catch (Exception e) {
            log.warn("Stripe call failed: {}", e.getClass().getSimpleName());
            throw new StripeException(503, "Could not reach Stripe. Please try again.");
        }
    }

    static String encode(Map<String, String> form) {
        StringJoiner j = new StringJoiner("&");
        form.forEach((k, v) -> {
            if (v != null) j.add(URLEncoder.encode(k, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(v, StandardCharsets.UTF_8));
        });
        return j.toString();
    }

    public static Map<String, String> form() {
        return new LinkedHashMap<>();
    }

    /**
     * Checks a webhook's Stripe-Signature header ("t=...,v1=...") against the endpoint's signing secret.
     * Rejects events older than five minutes.
     */
    public static boolean validSignature(String payload, String header, String secret) {
        if (payload == null || header == null || secret == null || secret.isBlank()) return false;
        String t = null;
        java.util.List<String> sigs = new java.util.ArrayList<>();
        for (String part : header.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) continue;
            if (kv[0].equals("t")) t = kv[1];
            if (kv[0].equals("v1")) sigs.add(kv[1]);
        }
        if (t == null || sigs.isEmpty()) return false;
        try {
            long ts = Long.parseLong(t);
            if (Math.abs(System.currentTimeMillis() / 1000 - ts) > 300) return false;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.trim().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] expected = mac.doFinal((t + "." + payload).getBytes(StandardCharsets.UTF_8));
            for (String s : sigs) {
                if (MessageDigest.isEqual(expected, HexFormat.of().parseHex(s))) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /** "test" or "live" from the key prefix, or null. */
    public static String mode(String key) {
        if (key == null) return null;
        if (key.startsWith("sk_test_") || key.startsWith("rk_test_") || key.startsWith("pk_test_")) return "test";
        if (key.startsWith("sk_live_") || key.startsWith("rk_live_") || key.startsWith("pk_live_")) return "live";
        return null;
    }
}
