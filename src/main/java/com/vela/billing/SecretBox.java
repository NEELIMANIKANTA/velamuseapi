package com.vela.billing;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Encrypts payment secrets (Stripe secret keys, webhook secrets) before they are stored.
 * The key comes from VELA_SECRETS_KEY (base64, 32 bytes). Without it the server creates one in
 * ~/.vela/secrets.key on first use, so set VELA_SECRETS_KEY in production and keep it safe:
 * stored secrets can't be read without it.
 */
@Slf4j
@Component
public class SecretBox {

    private static final String PREFIX = "enc1:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SecretKeySpec key;

    public SecretBox(@Value("${vela.secrets.key:${VELA_SECRETS_KEY:}}") String configured) {
        this.key = new SecretKeySpec(loadKey(configured), "AES");
    }

    private static byte[] loadKey(String configured) {
        try {
            if (configured != null && !configured.isBlank()) {
                byte[] k = Base64.getDecoder().decode(configured.trim());
                if (k.length == 32) return k;
                throw new IllegalStateException("VELA_SECRETS_KEY must be 32 bytes, base64-encoded");
            }
            Path file = Path.of(System.getProperty("user.home"), ".vela", "secrets.key");
            if (Files.exists(file)) return Base64.getDecoder().decode(Files.readString(file).trim());
            byte[] k = new byte[32];
            RANDOM.nextBytes(k);
            Files.createDirectories(file.getParent());
            Files.writeString(file, Base64.getEncoder().encodeToString(k));
            log.warn("VELA_SECRETS_KEY is not set: created {} to encrypt payment secrets. Set VELA_SECRETS_KEY in production.", file);
            return k;
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Could not read or create the secrets key", e);
        }
    }

    public String encrypt(String plain) {
        if (plain == null || plain.isBlank()) return null;
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] out = c.doFinal(plain.trim().getBytes(StandardCharsets.UTF_8));
            return PREFIX + Base64.getEncoder().encodeToString(ByteBuffer.allocate(iv.length + out.length).put(iv).put(out).array());
        } catch (Exception e) {
            throw new IllegalStateException("Could not encrypt a secret", e);
        }
    }

    public String decrypt(String stored) {
        if (stored == null || stored.isBlank()) return "";
        if (!stored.startsWith(PREFIX)) return stored;
        try {
            byte[] all = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.warn("A stored payment secret could not be decrypted (was VELA_SECRETS_KEY changed?)");
            return "";
        }
    }

    /** "sk_test_…4242" style hint for the admin screen; never the secret itself. */
    public static String hint(String plain) {
        if (plain == null || plain.isBlank()) return null;
        String p = plain.trim();
        String head = p.startsWith("sk_test_") ? "sk_test_" : p.startsWith("sk_live_") ? "sk_live_"
                : p.startsWith("rk_test_") ? "rk_test_" : p.startsWith("rk_live_") ? "rk_live_"
                : p.startsWith("whsec_") ? "whsec_" : "";
        return head + "…" + (p.length() > 4 ? p.substring(p.length() - 4) : "");
    }
}
