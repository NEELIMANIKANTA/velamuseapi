package com.vela.account;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Year;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The public website: home (service menu and salons without signing in, sign-in for every role),
 * Privacy Policy, Terms of Service, Support and Delete-your-account pages.
 * <p>
 * Pages are templates in {@code classpath:site/}; company details come from settings
 * ({@code VELA_LEGAL_NAME}, {@code VELA_CONTACT_EMAIL}, {@code VELA_POSTAL_ADDRESS},
 * {@code VELA_GOVERNING_STATE}, store links...). Values are HTML-escaped. Missing legal
 * details are logged at startup because the store listings need them.
 */
@Slf4j
@RestController
public class SiteController {

    static final Map<String, String[]> PAGES = Map.of(
            "index", new String[]{"%s · Hair consultations, booking and salon training",
                    "Book salon visits, keep your hair history and plan every service with a guided consultation."},
            "privacy", new String[]{"Privacy Policy · %s", "What %s collects, why, who it's shared with and your choices."},
            "terms", new String[]{"Terms of Service · %s", "The terms for using the %s apps, web app and website."},
            "support", new String[]{"Support · %s", "Help with signing in, bookings, text messages, notifications and your data."},
            "delete-account", new String[]{"Delete your account · %s", "How to delete your %s account and what happens to your data."});

    private final Map<String, String> tokens = new LinkedHashMap<>();
    private final Map<String, String> cache = new ConcurrentHashMap<>();

    public SiteController(@Value("${vela.site.brand:VELA MUSE}") String brand,
                          @Value("${vela.site.legal-name:}") String legalName,
                          @Value("${vela.site.contact-email:}") String email,
                          @Value("${vela.site.postal-address:}") String address,
                          @Value("${vela.site.governing-state:}") String state,
                          @Value("${vela.site.last-updated:November 10, 2026}") String updated,
                          @Value("${vela.site.web-app-url:/app/}") String appUrl,
                          @Value("${vela.site.ios-url:}") String iosUrl,
                          @Value("${vela.site.android-url:}") String androidUrl) {
        String b = esc(brand);
        String legal = legalName.isBlank() ? b : esc(legalName.trim());
        String mail = esc(email.trim());
        tokens.put("{{BRAND}}", b);
        tokens.put("{{LEGAL_NAME}}", legal);
        tokens.put("{{UPDATED}}", esc(updated));
        tokens.put("{{YEAR}}", String.valueOf(Year.now().getValue()));
        tokens.put("{{APP_URL}}", esc(appUrl));
        tokens.put("{{CONTACT}}", mail.isEmpty()
                ? "in the app (Profile &rsaquo; Privacy &amp; data) or through your salon"
                : "at <a href=\"mailto:" + mail + "\">" + mail + "</a>");
        tokens.put("{{CONTACT_PLAIN}}", mail.isEmpty()
                ? "in the app (Profile &rsaquo; Privacy &amp; data)"
                : "<a href=\"mailto:" + mail + "\">" + mail + "</a>");
        tokens.put("{{ADDRESS_P}}", address.isBlank() ? "" : "<p>Mail: " + legal + ", " + esc(address.trim()) + "</p>");
        tokens.put("{{GOVERNING_LAW}}", state.isBlank() ? ""
                : "These terms are governed by the laws of the State of " + esc(state.trim())
                + " and applicable US federal law, without regard to conflict-of-law rules, and any dispute that isn't "
                + "resolved informally will be decided by the state or federal courts located in " + esc(state.trim())
                + ", unless the law where you live gives you the right to bring it there.");
        boolean ios = iosUrl.startsWith("https://");
        boolean android = androidUrl.startsWith("https://");
        tokens.put("{{IOS_URL}}", ios ? esc(iosUrl) : "#");
        tokens.put("{{IOS_DISABLED}}", ios ? "" : "aria-disabled=\"true\"");
        tokens.put("{{IOS_LABEL}}", ios ? "Download on the" : "Coming soon to the");
        tokens.put("{{ANDROID_URL}}", android ? esc(androidUrl) : "#");
        tokens.put("{{ANDROID_DISABLED}}", android ? "" : "aria-disabled=\"true\"");
        tokens.put("{{ANDROID_LABEL}}", android ? "Get it on" : "Coming soon on");
        tokens.put("{{BRAND_RAW}}", brand);

        if (legalName.isBlank() || email.isBlank() || state.isBlank()) {
            log.warn("Website legal details missing (set VELA_LEGAL_NAME, VELA_CONTACT_EMAIL, VELA_GOVERNING_STATE) "
                    + "before publishing the Privacy Policy and Terms.");
        }
    }

    @GetMapping(value = {"/", "/index.html"}, produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> home() {
        return page("index");
    }

    @GetMapping(value = {"/privacy", "/privacy-policy"}, produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> privacy() {
        return page("privacy");
    }

    @GetMapping(value = {"/terms", "/terms-of-service"}, produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> terms() {
        return page("terms");
    }

    @GetMapping(value = "/support", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> support() {
        return page("support");
    }

    @GetMapping(value = "/delete-account", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> deleteAccount() {
        return page("delete-account");
    }

    /** Older app versions open these; send them to the website pages. */
    @GetMapping({"/api/v1/public/privacy", "/api/v1/public/terms"})
    public ResponseEntity<Void> legacyLegal(jakarta.servlet.http.HttpServletRequest req) {
        String to = req.getRequestURI().endsWith("terms") ? "/terms" : "/privacy";
        return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY).location(URI.create(to)).build();
    }

    @GetMapping(value = "/robots.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public String robots() {
        return "User-agent: *\nAllow: /\nDisallow: /api/\nDisallow: /app/\n";
    }

    private ResponseEntity<String> page(String name) {
        String html = cache.computeIfAbsent(name, this::render);
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)))
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8)).body(html);
    }

    private String render(String name) {
        String[] meta = PAGES.get(name);
        String brand = tokens.get("{{BRAND}}");
        String head = read("site/partials/head.html")
                .replace("{{TITLE}}", meta[0].formatted(brand))
                .replace("{{DESCRIPTION}}", meta[1].contains("%s") ? meta[1].formatted(brand) : meta[1]);
        String out = read("site/pages/" + name + ".html")
                .replace("{{HEAD}}", head)
                .replace("{{FOOT}}", read("site/partials/foot.html"));
        for (Map.Entry<String, String> t : tokens.entrySet()) out = out.replace(t.getKey(), t.getValue());
        return out;
    }

    private static String read(String path) {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Missing website template " + path, e);
        }
    }

    private static String esc(String s) {
        return HtmlUtils.htmlEscape(s == null ? "" : s);
    }
}
