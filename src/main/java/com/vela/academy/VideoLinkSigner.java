package com.vela.academy;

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
 * Short-lived playback links for Academy videos.
 *
 * Browsers (and some players) can't send an Authorization header with a video request, so
 * after the normal access check the app asks for a link that works for one video for a few
 * hours: {@code ?exp=<epoch seconds>&sig=<HMAC>}. The key is derived from the JWT secret, so
 * there is nothing extra to configure.
 */
@Component
public class VideoLinkSigner {

    static final long VALID_SECONDS = 3 * 60 * 60;

    private final byte[] key;

    public VideoLinkSigner(@Value("${jwt.secret}") String jwtSecret) {
        try {
            key = MessageDigest.getInstance("SHA-256")
                    .digest(("vela-video-link:" + jwtSecret).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public long expiry() {
        return Instant.now().getEpochSecond() + VALID_SECONDS;
    }

    public String sign(String videoId, long exp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] sig = mac.doFinal((videoId + ":" + exp).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        } catch (Exception e) {
            throw new IllegalStateException("Could not sign video link", e);
        }
    }

    /** True if the link is for this video, untampered and not expired. */
    public boolean valid(String videoId, Long exp, String sig) {
        if (videoId == null || exp == null || sig == null || sig.isBlank()) return false;
        if (exp < Instant.now().getEpochSecond()) return false;
        return MessageDigest.isEqual(sign(videoId, exp).getBytes(StandardCharsets.US_ASCII),
                sig.getBytes(StandardCharsets.US_ASCII));
    }
}
