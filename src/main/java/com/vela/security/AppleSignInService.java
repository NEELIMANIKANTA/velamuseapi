package com.vela.security;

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
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Talks to Apple's Sign in with Apple REST API with our Apple key (.p8):
 * <ul>
 *   <li>after sign-in, swaps the one-time authorization code for a refresh token we keep;</li>
 *   <li>when the person deletes their account, revokes that token (required by App Store Review
 *       Guideline 5.1.1(v) for apps that offer Sign in with Apple).</li>
 * </ul>
 * Settings: {@code APPLE_TEAM_ID}, {@code APPLE_KEY_ID}, {@code APPLE_PRIVATE_KEY_FILE} (path to the .p8)
 * or {@code APPLE_PRIVATE_KEY}. Without them sign-in still works; the token swap and revoke are skipped.
 */
@Slf4j
@Component
public class AppleSignInService {

    private final JsonMapper json;
    private final String teamId;
    private final String keyId;
    private final String clientId;
    private final String baseUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private PrivateKey key;

    public AppleSignInService(JsonMapper json,
                              @Value("${vela.apple.team-id:}") String teamId,
                              @Value("${vela.apple.key-id:}") String keyId,
                              @Value("${vela.apple.private-key-file:}") String keyFile,
                              @Value("${vela.apple.private-key:}") String keyInline,
                              @Value("${vela.apple.client-ids:com.velamuse.app}") String clientIds,
                              @Value("${vela.apple.base-url:https://appleid.apple.com}") String baseUrl) {
        this.json = json;
        this.teamId = teamId.trim();
        this.keyId = keyId.trim();
        this.clientId = clientIds.split(",")[0].trim();
        this.baseUrl = baseUrl.replaceAll("/$", "");
        try {
            String pem = !keyInline.isBlank() ? keyInline : (!keyFile.isBlank() ? Files.readString(Path.of(keyFile.trim())) : "");
            String b64 = pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "")
                    .replace("\\n", "").replaceAll("\\s", "");
            if (!b64.isEmpty()) {
                key = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(b64)));
            }
        } catch (Exception e) {
            log.warn("Sign in with Apple: could not read the Apple private key ({})", e.getClass().getSimpleName());
        }
        log.info("Sign in with Apple token revoke: {}", enabled() ? "on" : "off (APPLE_TEAM_ID / APPLE_KEY_ID / key not set)");
    }

    public boolean enabled() {
        return key != null && !teamId.isEmpty() && !keyId.isEmpty();
    }

    /** One-time authorization code from the app → long-lived refresh token (null if not possible). */
    public String exchangeCode(String authorizationCode) {
        if (!enabled() || authorizationCode == null || authorizationCode.isBlank()) return null;
        try {
            HttpResponse<String> res = post("/auth/token", Map.of(
                    "client_id", clientId, "client_secret", clientSecret(),
                    "code", authorizationCode.trim(), "grant_type", "authorization_code"));
            if (res.statusCode() / 100 != 2) {
                log.warn("Apple token exchange refused: HTTP {}", res.statusCode());
                return null;
            }
            JsonNode n = json.readTree(res.body());
            String rt = n.path("refresh_token").asText(null);
            return rt == null || rt.isBlank() ? null : rt;
        } catch (Exception e) {
            log.warn("Apple token exchange failed: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    /** Revokes the person's Apple sign-in for this app. Returns true when Apple accepted it. */
    public boolean revoke(String refreshToken) {
        if (!enabled() || refreshToken == null || refreshToken.isBlank()) return false;
        try {
            HttpResponse<String> res = post("/auth/revoke", Map.of(
                    "client_id", clientId, "client_secret", clientSecret(),
                    "token", refreshToken, "token_type_hint", "refresh_token"));
            boolean ok = res.statusCode() / 100 == 2;
            if (!ok) log.warn("Apple token revoke refused: HTTP {}", res.statusCode());
            return ok;
        } catch (Exception e) {
            log.warn("Apple token revoke failed: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private HttpResponse<String> post(String path, Map<String, String> form) throws Exception {
        String body = form.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return http.send(HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Apple's client secret: an ES256 JWT signed with our .p8 key, valid for 5 minutes. */
    String clientSecret() throws Exception {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "ES256");
        header.put("kid", keyId);
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", teamId);
        claims.put("iat", now);
        claims.put("exp", now + 300);
        claims.put("aud", "https://appleid.apple.com");
        claims.put("sub", clientId);
        String unsigned = b64(json.writeValueAsBytes(header)) + "." + b64(json.writeValueAsBytes(claims));
        Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
        s.initSign(key);
        s.update(unsigned.getBytes(StandardCharsets.US_ASCII));
        return unsigned + "." + b64(s.sign());
    }

    private static String b64(byte[] b) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
