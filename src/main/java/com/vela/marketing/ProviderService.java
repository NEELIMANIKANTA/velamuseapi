package com.vela.marketing;

import com.vela.billing.SecretBox;
import com.vela.notify.SmsSender;
import com.vela.security.AccessRules;
import com.vela.security.UserPrincipal;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Text and WhatsApp sending keys (a business's own, or the Vela Muse default) and the actual sending.
 * A business uses its own keys when they are turned on, otherwise the default; texts can also fall back to
 * the server's Twilio settings. Secrets are encrypted, never logged and never returned to screens.
 */
@Slf4j
@Service
public class ProviderService {

    /** Where a channel's messages go out from. */
    public enum Source { OWN, DEFAULT, SERVER, NONE }

    public record Resolved(Source source, ProviderCatalog.Provider provider, Map<String, String> settings, Map<String, String> secrets) {
    }

    private final MessageProviderRepository repo;
    private final SecretBox box;
    private final SmsSender serverSms;
    private final AccessRules access;
    private final JsonMapper json;
    private final String twilioBase;
    private final String metaBase;
    private final boolean allowLocal;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public ProviderService(MessageProviderRepository repo, SecretBox box, SmsSender serverSms, AccessRules access, JsonMapper json,
                           @Value("${vela.providers.twilio-base:https://api.twilio.com}") String twilioBase,
                           @Value("${vela.providers.meta-base:https://graph.facebook.com/v21.0}") String metaBase,
                           @Value("${vela.providers.allow-local:false}") boolean allowLocal) {
        this.repo = repo;
        this.box = box;
        this.serverSms = serverSms;
        this.access = access;
        this.json = json;
        this.twilioBase = trimSlash(twilioBase);
        this.metaBase = trimSlash(metaBase);
        this.allowLocal = allowLocal;
    }

    private static String trimSlash(String s) {
        return s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
    }

    static void requireTextChannel(Channel c) {
        if (c != Channel.SMS && c != Channel.WHATSAPP) throw new IllegalArgumentException("Choose texts or WhatsApp");
    }

    // ------------------------------------------------------------------ reading

    @SuppressWarnings("unchecked")
    private Map<String, String> map(String text) {
        if (text == null || text.isBlank()) return new LinkedHashMap<>();
        try {
            Map<String, Object> raw = json.readValue(text, Map.class);
            Map<String, String> out = new LinkedHashMap<>();
            raw.forEach((k, v) -> {
                if (v != null) out.put(k, String.valueOf(v));
            });
            return out;
        } catch (RuntimeException e) {
            return new LinkedHashMap<>();
        }
    }

    private Map<String, String> secretsOf(MessageProvider p) {
        return map(box.decrypt(p.getSecretsEnc()));
    }

    private Optional<MessageProvider> row(Long salonId, Channel c) {
        return repo.findByScopeKeyAndChannel(MessageProvider.scopeOf(salonId), c.name());
    }

    private Optional<Resolved> usable(MessageProvider p, Source source) {
        if (p == null || !Boolean.TRUE.equals(p.getEnabled())) return Optional.empty();
        Channel c = Channel.valueOf(p.getChannel());
        return ProviderCatalog.find(c, p.getProvider()).map(prov -> new Resolved(source, prov, map(p.getSettingsJson()), secretsOf(p)));
    }

    /** The keys this business's messages on this channel use right now, if any. */
    @Transactional(readOnly = true)
    public Resolved resolve(Long salonId, Channel c) {
        if (c == Channel.IN_APP || c == Channel.EMAIL) return null;
        if (salonId != null) {
            Optional<Resolved> own = usable(row(salonId, c).orElse(null), Source.OWN);
            if (own.isPresent()) return own.get();
        }
        Optional<Resolved> def = usable(row(null, c).orElse(null), Source.DEFAULT);
        if (def.isPresent()) return def.get();
        if (c == Channel.SMS && serverSms.enabled()) return new Resolved(Source.SERVER, null, Map.of(), Map.of());
        return null;
    }

    public Source sourceOf(Long salonId, Channel c) {
        Resolved r = resolve(salonId, c);
        return r == null ? Source.NONE : r.source();
    }

    /** For the settings screen: the saved keys (secrets only as hints), what is in use, and the services offered. */
    @Transactional(readOnly = true)
    public Map<String, Object> view(Long salonId, Channel c) {
        requireTextChannel(c);
        boolean admin = AccessRules.isAdmin(access.current());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("channel", c.name());
        MessageProvider p = row(salonId, c).orElse(null);
        if (p != null) {
            Map<String, Object> own = new LinkedHashMap<>();
            own.put("provider", p.getProvider());
            own.put("enabled", Boolean.TRUE.equals(p.getEnabled()));
            own.put("settings", map(p.getSettingsJson()));
            Map<String, Object> hints = new LinkedHashMap<>();
            secretsOf(p).forEach((k, v) -> hints.put(k, SecretBox.hint(v)));
            own.put("secretHints", hints);
            own.put("updatedBy", p.getUpdatedBy());
            own.put("updatedAt", p.getUpdatedAt());
            m.put("saved", own);
        } else {
            m.put("saved", null);
        }
        Source src = sourceOf(salonId, c);
        m.put("inUse", src.name());
        m.put("ready", src != Source.NONE);
        if (salonId != null) {
            Source def = row(null, c).flatMap(x -> usable(x, Source.DEFAULT)).isPresent() ? Source.DEFAULT
                    : c == Channel.SMS && serverSms.enabled() ? Source.SERVER : Source.NONE;
            m.put("defaultAvailable", def != Source.NONE);
        }
        m.put("providers", ProviderCatalog.json(c, admin));
        return m;
    }

    // ------------------------------------------------------------------ saving

    public record Input(String provider, Boolean enabled, Map<String, String> settings, Map<String, String> secrets) {
    }

    @Transactional
    public Map<String, Object> save(Long salonId, Channel c, Input in) {
        requireTextChannel(c);
        UserPrincipal me = access.current();
        boolean admin = AccessRules.isAdmin(me);
        if (in == null || in.provider() == null) throw new IllegalArgumentException("Choose a service");
        ProviderCatalog.Provider prov = ProviderCatalog.find(c, in.provider())
                .orElseThrow(() -> new IllegalArgumentException("Choose a service from the list"));
        if (prov.adminOnly() && !admin) throw new IllegalArgumentException("Ask Vela Muse support to connect " + prov.name());
        MessageProvider p = row(salonId, c).orElseGet(() -> MessageProvider.builder()
                .salonId(salonId).scopeKey(MessageProvider.scopeOf(salonId)).channel(c.name()).enabled(false).build());
        boolean switching = p.getProvider() != null && !p.getProvider().equalsIgnoreCase(prov.code());
        Map<String, String> settings = switching ? new LinkedHashMap<>() : map(p.getSettingsJson());
        Map<String, String> secrets = switching || p.getSecretsEnc() == null ? new LinkedHashMap<>() : secretsOf(p);
        if (in.settings() != null) {
            in.settings().forEach((k, v) -> prov.field(k).filter(f -> !f.secret()).ifPresent(f -> {
                String t = v == null ? "" : v.trim();
                if (t.length() > 4000) throw new IllegalArgumentException(f.label() + " is too long");
                if (t.isEmpty()) settings.remove(k);
                else settings.put(k, t);
            }));
        }
        if (in.secrets() != null) {
            in.secrets().forEach((k, v) -> prov.field(k).filter(ProviderCatalog.Field::secret).ifPresent(f -> {
                if (v != null && !v.isBlank()) secrets.put(k, v.trim());
            }));
        }
        for (ProviderCatalog.Field f : prov.fields()) {
            if (!f.secret() && f.defaultValue() != null && !settings.containsKey(f.key())) settings.put(f.key(), f.defaultValue());
        }
        validate(prov, settings);
        boolean enable = in.enabled() != null ? in.enabled() : Boolean.TRUE.equals(p.getEnabled());
        if (enable) {
            for (ProviderCatalog.Field f : prov.fields()) {
                boolean has = f.secret() ? notBlank(secrets.get(f.key())) : notBlank(settings.get(f.key()));
                if (f.required() && !has) throw new IllegalArgumentException("Fill in " + f.label() + " before turning this on");
            }
            if ("TWILIO".equals(prov.code()) && c == Channel.SMS
                    && !notBlank(settings.get("messagingServiceSid")) && !notBlank(settings.get("fromNumber"))) {
                throw new IllegalArgumentException("Fill in the messaging service SID or the from number");
            }
        }
        p.setProvider(prov.code());
        p.setEnabled(enable);
        p.setSettingsJson(json.writeValueAsString(settings));
        p.setSecretsEnc(secrets.isEmpty() ? null : box.encrypt(json.writeValueAsString(secrets)));
        p.setUpdatedBy(me.getEmail());
        repo.save(p);
        return view(salonId, c);
    }

    @Transactional
    public Map<String, Object> remove(Long salonId, Channel c) {
        requireTextChannel(c);
        row(salonId, c).ifPresent(repo::delete);
        return view(salonId, c);
    }

    private void validate(ProviderCatalog.Provider prov, Map<String, String> s) {
        if (notBlank(s.get("fromNumber")) && !s.get("fromNumber").matches("\\+[1-9]\\d{7,14}")) {
            throw new IllegalArgumentException("Enter the from number with the country code, like +15551234567");
        }
        if (notBlank(s.get("accountSid")) && !s.get("accountSid").matches("AC[0-9a-fA-F]{32}")) {
            throw new IllegalArgumentException("The Twilio account SID starts with AC and has 34 characters");
        }
        if ("GENERIC_HTTP".equals(prov.code())) {
            if (notBlank(s.get("url"))) checkUrl(s.get("url"));
            String fmt = s.getOrDefault("format", "JSON").toUpperCase(Locale.ROOT);
            if (!fmt.equals("JSON") && !fmt.equals("FORM")) throw new IllegalArgumentException("Body format is JSON or FORM");
            s.put("format", fmt);
            if (notBlank(s.get("authHeader")) && !s.get("authHeader").matches("[A-Za-z0-9-]{1,60}")) {
                throw new IllegalArgumentException("Enter a header name like Authorization");
            }
        }
        if (notBlank(s.get("templateParams"))) {
            for (String v : s.get("templateParams").split(",")) {
                if (!v.isBlank() && !Set.of("firstName", "businessName", "message", "bookLink").contains(v.trim())) {
                    throw new IllegalArgumentException("Template variables can be firstName, businessName, message or bookLink");
                }
            }
        }
    }

    /** https only, and never this server's own network (unless allowed for local testing). */
    void checkUrl(String url) {
        URI u;
        try {
            u = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Enter a full web address starting with https://");
        }
        boolean https = "https".equalsIgnoreCase(u.getScheme());
        if (u.getHost() == null || !(https || allowLocal && "http".equalsIgnoreCase(u.getScheme()))) {
            throw new IllegalArgumentException("Enter a full web address starting with https://");
        }
        checkHost(u.getHost());
    }

    /** Refuses addresses inside this server's network (loopback, private, link-local). */
    public void checkHost(String host) {
        if (allowLocal) return;
        try {
            for (InetAddress a : InetAddress.getAllByName(host)) {
                if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress()
                        || a.isMulticastAddress()) {
                    throw new IllegalArgumentException("That address isn't allowed. Use the service's public address.");
                }
            }
        } catch (java.net.UnknownHostException e) {
            throw new IllegalArgumentException("Couldn't find " + host + ". Check the address.");
        }
    }

    // ------------------------------------------------------------------ sending

    /**
     * Sends one message now. vars: firstName, businessName, bookLink (message is the text itself).
     * Returns null when the service accepted it, otherwise a short reason.
     */
    public String send(Resolved r, Channel c, String toE164, String message, Map<String, String> vars) {
        if (r == null) return c == Channel.WHATSAPP ? "WhatsApp isn't set up" : "Texting isn't set up";
        if (toE164 == null || !toE164.matches("\\+[1-9]\\d{7,14}")) return "No valid mobile number";
        if (r.source() == Source.SERVER) {
            return serverSms.send(toE164, message) ? null : "Texting is off on the server";
        }
        Map<String, String> all = new HashMap<>(vars == null ? Map.of() : vars);
        all.put("message", message);
        all.put("to", toE164);
        try {
            HttpRequest req = switch (r.provider().code()) {
                case "TWILIO" -> twilio(r, c, toE164, message, all);
                case "META_CLOUD" -> meta(r, toE164, all);
                default -> generic(r, all);
            };
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 == 2) return null;
            String body = res.body() == null ? "" : res.body().replaceAll("\\s+", " ");
            log.warn("{} {} to {} refused: HTTP {}", r.provider().code(), c, SmsSender.mask(toE164), res.statusCode());
            return "Refused (HTTP " + res.statusCode() + ")" + (body.isBlank() ? "" : ": " + cut(body, 160));
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        } catch (Exception e) {
            log.warn("{} {} to {} failed: {}", r.provider().code(), c, SmsSender.mask(toE164), e.getClass().getSimpleName());
            return "Couldn't reach the service (" + e.getClass().getSimpleName() + ")";
        }
    }

    private HttpRequest twilio(Resolved r, Channel c, String to, String message, Map<String, String> vars) {
        Map<String, String> s = r.settings();
        String sid = s.get("accountSid");
        Map<String, String> form = new LinkedHashMap<>();
        if (c == Channel.WHATSAPP) {
            form.put("To", "whatsapp:" + to);
            form.put("From", "whatsapp:" + s.get("fromNumber"));
            if (notBlank(s.get("contentSid"))) {
                form.put("ContentSid", s.get("contentSid"));
                Map<String, String> cv = new LinkedHashMap<>();
                List<String> params = params(s);
                for (int i = 0; i < params.size(); i++) cv.put(String.valueOf(i + 1), vars.getOrDefault(params.get(i), ""));
                form.put("ContentVariables", json.writeValueAsString(cv));
            } else {
                form.put("Body", cut(message, 1500));
            }
        } else {
            form.put("To", to);
            if (notBlank(s.get("messagingServiceSid"))) form.put("MessagingServiceSid", s.get("messagingServiceSid"));
            else form.put("From", s.get("fromNumber"));
            form.put("Body", cut(message, 640));
        }
        return HttpRequest.newBuilder()
                .uri(URI.create(twilioBase + "/2010-04-01/Accounts/" + enc(sid) + "/Messages.json"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                        (sid + ":" + r.secrets().getOrDefault("authToken", "")).getBytes(StandardCharsets.UTF_8)))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(formBody(form)))
                .build();
    }

    private HttpRequest meta(Resolved r, String to, Map<String, String> vars) {
        Map<String, String> s = r.settings();
        Map<String, Object> template = new LinkedHashMap<>();
        template.put("name", s.get("templateName"));
        template.put("language", Map.of("code", s.getOrDefault("templateLanguage", "en_US")));
        List<String> params = params(s);
        if (!params.isEmpty()) {
            List<Map<String, String>> ps = params.stream()
                    .map(p -> Map.of("type", "text", "text", cut(vars.getOrDefault(p, ""), 1000))).toList();
            template.put("components", List.of(Map.of("type", "body", "parameters", ps)));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("messaging_product", "whatsapp");
        body.put("to", to.substring(1));
        body.put("type", "template");
        body.put("template", template);
        return HttpRequest.newBuilder()
                .uri(URI.create(metaBase + "/" + enc(s.get("phoneNumberId")) + "/messages"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + r.secrets().getOrDefault("accessToken", ""))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
    }

    private HttpRequest generic(Resolved r, Map<String, String> vars) {
        Map<String, String> s = r.settings();
        checkUrl(s.get("url"));
        boolean form = "FORM".equals(s.get("format"));
        String template = s.getOrDefault("bodyTemplate", ProviderCatalog.GENERIC_BODY);
        StringBuilder out = new StringBuilder();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{\\{\\s*([a-zA-Z]+)\\s*}}").matcher(template);
        while (m.find()) {
            String v = vars.getOrDefault(m.group(1), "");
            String safe = form ? enc(v) : jsonEscape(v);
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(safe));
        }
        m.appendTail(out);
        HttpRequest.Builder b = HttpRequest.newBuilder().uri(URI.create(s.get("url").trim())).timeout(Duration.ofSeconds(20))
                .header("Content-Type", form ? "application/x-www-form-urlencoded" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(out.toString()));
        String value = r.secrets().get("authValue");
        if (notBlank(value)) b.header(notBlank(s.get("authHeader")) ? s.get("authHeader") : "Authorization", value);
        return b.build();
    }

    /** Sends a test to one number with the saved keys of exactly this scope (not the fallback). */
    @Transactional(readOnly = true)
    public Map<String, Object> test(Long salonId, Channel c, String to, String businessName) {
        requireTextChannel(c);
        String e164 = SmsSender.toE164("+1", to);
        if (e164 == null) throw new IllegalArgumentException("Enter the mobile number to send the test to, like +15551234567");
        MessageProvider p = row(salonId, c).orElseThrow(() -> new IllegalArgumentException("Save the keys first"));
        ProviderCatalog.Provider prov = ProviderCatalog.find(c, p.getProvider()).orElseThrow();
        Resolved r = new Resolved(salonId == null ? Source.DEFAULT : Source.OWN, prov, map(p.getSettingsJson()), secretsOf(p));
        String name = businessName == null ? "Vela Muse" : businessName;
        String err = send(r, c, e164, name + ": this is a test message from Vela Muse. Your " + (c == Channel.SMS ? "text" : "WhatsApp")
                + " keys work.", Map.of("firstName", "there", "businessName", name, "bookLink", ""));
        return Map.of("sent", err == null, "message", err == null ? "Test sent to " + SmsSender.mask(e164) + "." : "Couldn't send: " + err);
    }

    // ------------------------------------------------------------------ helpers

    private static List<String> params(Map<String, String> s) {
        String p = s.get("templateParams");
        if (p == null || p.isBlank()) return List.of();
        return Arrays.stream(p.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    private static String formBody(Map<String, String> form) {
        return form.entrySet().stream().map(e -> enc(e.getKey()) + "=" + enc(e.getValue())).collect(Collectors.joining("&"));
    }

    private static String enc(String v) {
        return URLEncoder.encode(v == null ? "" : v, StandardCharsets.UTF_8);
    }

    static String jsonEscape(String v) {
        StringBuilder b = new StringBuilder();
        for (char ch : v.toCharArray()) {
            switch (ch) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (ch < 0x20) b.append(String.format("\\u%04x", (int) ch));
                    else b.append(ch);
                }
            }
        }
        return b.toString();
    }

    private static String cut(String s, int max) {
        return s == null ? "" : s.length() > max ? s.substring(0, max) : s;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
