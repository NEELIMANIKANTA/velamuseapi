package com.vela.notify;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Sends phone notifications through Firebase Cloud Messaging (HTTP v1).
 * <p>
 * Off until the server has a Firebase service-account key: {@code FIREBASE_SERVICE_ACCOUNT_FILE}
 * (path to the downloaded JSON) or {@code FIREBASE_SERVICE_ACCOUNT_JSON} (its contents).
 * The key never goes into code or logs. Tokens Firebase reports as invalid are removed.
 */
@Slf4j
@Component
public class PushSender {

    private static final String SCOPE = "https://www.googleapis.com/auth/firebase.messaging";

    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "push-sender");
        t.setDaemon(true);
        return t;
    });

    private String projectId;
    private String clientEmail;
    private String tokenUri;
    private PrivateKey key;
    private String accessToken;
    private Instant accessTokenExpiry = Instant.EPOCH;

    public PushSender(JsonMapper json,
                      @Value("${vela.push.service-account-file:}") String file,
                      @Value("${vela.push.service-account-json:}") String inline) {
        this.json = json;
        try {
            String raw = !inline.isBlank() ? inline : (!file.isBlank() ? Files.readString(Path.of(file.trim())) : null);
            if (raw != null) {
                JsonNode n = json.readTree(raw);
                projectId = n.path("project_id").asText(null);
                clientEmail = n.path("client_email").asText(null);
                tokenUri = n.path("token_uri").asText("https://oauth2.googleapis.com/token");
                key = parseKey(n.path("private_key").asText(""));
            }
        } catch (Exception e) {
            log.warn("Phone notifications: could not read the Firebase service account ({})", e.getClass().getSimpleName());
            key = null;
        }
        log.info("Phone notifications: {}", enabled() ? "on (Firebase project " + projectId + ")" : "off (no Firebase service account)");
    }

    public boolean enabled() {
        return key != null && projectId != null && clientEmail != null;
    }

    /**
     * Queue one notification to each token. {@code onInvalid} receives tokens Firebase says are
     * no longer valid (app uninstalled, signed out), so the caller can delete them.
     */
    public void send(Collection<String> tokens, String title, String body, Map<String, String> data, int badge,
                     Consumer<String> onInvalid) {
        send(tokens, title, body, null, data, badge, onInvalid);
    }

    /** As above, with a picture in the notification ({@code imageUrl}: a full http(s) link, or null). */
    public void send(Collection<String> tokens, String title, String body, String imageUrl, Map<String, String> data,
                     int badge, Consumer<String> onInvalid) {
        if (!enabled() || tokens.isEmpty()) return;
        List<String> copy = List.copyOf(tokens);
        pool.submit(() -> {
            for (String t : copy) deliver(t, title, body, imageUrl, data, badge, onInvalid);
        });
    }

    private void deliver(String token, String title, String body, String imageUrl, Map<String, String> data, int badge,
                         Consumer<String> onInvalid) {
        try {
            boolean picture = imageUrl != null && !imageUrl.isBlank();
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("token", token);
            Map<String, Object> notification = new LinkedHashMap<>();
            notification.put("title", title);
            notification.put("body", body == null ? "" : body);
            if (picture) notification.put("image", imageUrl);
            message.put("notification", notification);
            message.put("data", data);
            message.put("android", Map.of("priority", "HIGH"));
            Map<String, Object> aps = new LinkedHashMap<>(Map.of("sound", "default", "badge", badge));
            Map<String, Object> apns = new LinkedHashMap<>();
            if (picture) {
                // iPhone shows the picture only with a notification service extension in the app.
                aps.put("mutable-content", 1);
                apns.put("fcm_options", Map.of("image", imageUrl));
            }
            apns.put("payload", Map.of("aps", aps));
            message.put("apns", apns);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://fcm.googleapis.com/v1/projects/" + projectId + "/messages:send"))
                    .timeout(Duration.ofSeconds(20))
                    .header("Authorization", "Bearer " + accessToken())
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("message", message))))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            int code = res.statusCode();
            if (code / 100 == 2) return;
            if (code == 404 || (code == 400 && res.body().contains("INVALID_ARGUMENT") && res.body().contains("token"))
                    || res.body().contains("UNREGISTERED")) {
                onInvalid.accept(token);
            } else {
                log.warn("Phone notification refused by Firebase: HTTP {}", code);
            }
        } catch (Exception e) {
            log.warn("Phone notification failed: {}", e.getClass().getSimpleName());
        }
    }

    /** OAuth access token from the service account (cached until shortly before it expires). */
    private synchronized String accessToken() throws Exception {
        if (accessToken != null && Instant.now().isBefore(accessTokenExpiry.minusSeconds(120))) return accessToken;
        long now = Instant.now().getEpochSecond();
        String header = b64(json.writeValueAsBytes(Map.of("alg", "RS256", "typ", "JWT")));
        String claims = b64(json.writeValueAsBytes(Map.of(
                "iss", clientEmail, "scope", SCOPE, "aud", tokenUri, "iat", now, "exp", now + 3600)));
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(key);
        sig.update((header + "." + claims).getBytes(StandardCharsets.US_ASCII));
        String assertion = header + "." + claims + "." + b64(sig.sign());
        String form = "grant_type=" + URLEncoder.encode("urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                + "&assertion=" + URLEncoder.encode(assertion, StandardCharsets.UTF_8);
        HttpResponse<String> res = http.send(HttpRequest.newBuilder().uri(URI.create(tokenUri))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() / 100 != 2) throw new IllegalStateException("Google token endpoint HTTP " + res.statusCode());
        JsonNode n = json.readTree(res.body());
        accessToken = n.path("access_token").asText();
        accessTokenExpiry = Instant.now().plusSeconds(n.path("expires_in").asLong(3600));
        return accessToken;
    }

    private static PrivateKey parseKey(String pem) throws Exception {
        String base64 = pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "")
                .replace("\\n", "").replaceAll("\\s", "");
        if (base64.isEmpty()) return null;
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
    }

    private static String b64(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
