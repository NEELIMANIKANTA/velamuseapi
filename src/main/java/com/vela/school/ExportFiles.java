package com.vela.school;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finished export files kept for ten minutes behind a random link, for the phone app: it can't send its sign-in
 * with a browser download, so it asks for a link and opens that. The file is made (and access checked) when the
 * link is asked for, so the link only ever gives back what that person could see then.
 */
@Component
public class ExportFiles {

    public static final int VALID_SECONDS = 600;
    private static final int MAX_FILES = 200;

    public record File(byte[] bytes, String name, String contentType, long expiresAt) {}

    private final Map<String, File> files = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    /** Keeps the file and returns its token. */
    public String keep(byte[] bytes, String name, String contentType) {
        long now = System.currentTimeMillis();
        files.values().removeIf(f -> f.expiresAt() < now);
        if (files.size() >= MAX_FILES) throw new IllegalArgumentException("Too many exports at once. Try again in a few minutes.");
        byte[] t = new byte[24];
        random.nextBytes(t);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(t);
        files.put(token, new File(bytes, name, contentType, now + VALID_SECONDS * 1000L));
        return token;
    }

    /** The file, or null when the link is wrong or has expired. */
    public File get(String token) {
        File f = token == null ? null : files.get(token);
        if (f == null) return null;
        if (f.expiresAt() < System.currentTimeMillis()) {
            files.remove(token);
            return null;
        }
        return f;
    }
}
