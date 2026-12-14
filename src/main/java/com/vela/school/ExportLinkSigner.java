package com.vela.school;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;

/**
 * Ten-minute download links for the school export, for the phone app: it opens the link in the browser,
 * which can't send a sign-in header. Access is checked when the link is made. The key comes from the JWT
 * secret, so there is nothing extra to set up.
 */
@Component
public class ExportLinkSigner {

    static final long VALID_SECONDS = 10 * 60;

    private final byte[] key;

    public ExportLinkSigner(@Value("${jwt.secret}") String jwtSecret) {
        try {
            key = MessageDigest.getInstance("SHA-256").digest(("vela-school-export:" + jwtSecret).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public long expiry() {
        return Instant.now().getEpochSecond() + VALID_SECONDS;
    }

    public String sign(String payload, long exp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal((payload + ":" + exp).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Could not sign the export link", e);
        }
    }

    public boolean valid(String payload, Long exp, String sig) {
        if (payload == null || exp == null || sig == null || sig.isBlank() || exp < Instant.now().getEpochSecond()) return false;
        return MessageDigest.isEqual(sign(payload, exp).getBytes(StandardCharsets.US_ASCII), sig.getBytes(StandardCharsets.US_ASCII));
    }
}
