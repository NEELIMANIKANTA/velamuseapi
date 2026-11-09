package com.vela.notify;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * Sends text messages through Twilio's REST API.
 * <p>
 * Off until the server has {@code TWILIO_ACCOUNT_SID}, {@code TWILIO_AUTH_TOKEN} and either
 * {@code TWILIO_MESSAGING_SERVICE_SID} (recommended: it handles STOP/HELP and US 10DLC registration)
 * or {@code TWILIO_FROM_NUMBER}. Credentials come from the environment, never from code.
 * Phone numbers are masked in logs and message text is never logged.
 */
@Slf4j
@Component
public class SmsSender {

    private final String accountSid;
    private final String authToken;
    private final String messagingServiceSid;
    private final String fromNumber;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "sms-sender");
        t.setDaemon(true);
        return t;
    });

    public SmsSender(@Value("${vela.sms.twilio.account-sid:}") String accountSid,
                     @Value("${vela.sms.twilio.auth-token:}") String authToken,
                     @Value("${vela.sms.twilio.messaging-service-sid:}") String messagingServiceSid,
                     @Value("${vela.sms.twilio.from-number:}") String fromNumber) {
        this.accountSid = accountSid == null ? "" : accountSid.trim();
        this.authToken = authToken == null ? "" : authToken.trim();
        this.messagingServiceSid = messagingServiceSid == null ? "" : messagingServiceSid.trim();
        this.fromNumber = fromNumber == null ? "" : fromNumber.trim();
        log.info("Text messages: {}", enabled() ? "on (Twilio)" : "off (no Twilio settings)");
    }

    public boolean enabled() {
        return !accountSid.isEmpty() && !authToken.isEmpty() && (!messagingServiceSid.isEmpty() || !fromNumber.isEmpty());
    }

    String authToken() {
        return authToken;
    }

    /** Queue a text; returns false when texting is off or the number is unusable. */
    public boolean send(String toE164, String body) {
        if (toE164 == null || !toE164.matches("\\+[1-9]\\d{7,14}") || body == null || body.isBlank()) {
            return false;
        }
        if (!enabled()) {
            log.debug("Texting is off; not sent to {}", mask(toE164));
            return false;
        }
        pool.submit(() -> deliver(toE164, body));
        return true;
    }

    private void deliver(String to, String body) {
        try {
            Map<String, String> form = new LinkedHashMap<>();
            form.put("To", to);
            if (!messagingServiceSid.isEmpty()) form.put("MessagingServiceSid", messagingServiceSid);
            else form.put("From", fromNumber);
            form.put("Body", body.length() > 640 ? body.substring(0, 640) : body);
            String encoded = form.entrySet().stream()
                    .map(e -> enc(e.getKey()) + "=" + enc(e.getValue()))
                    .collect(Collectors.joining("&"));
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.twilio.com/2010-04-01/Accounts/" + enc(accountSid) + "/Messages.json"))
                    .timeout(Duration.ofSeconds(20))
                    .header("Authorization", "Basic " + Base64.getEncoder()
                            .encodeToString((accountSid + ":" + authToken).getBytes(StandardCharsets.UTF_8)))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(encoded))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 == 2) {
                log.info("Text sent to {}", mask(to));
            } else {
                log.warn("Text to {} refused by Twilio: HTTP {}", mask(to), res.statusCode());
            }
        } catch (Exception e) {
            log.warn("Text to {} failed: {}", mask(to), e.getClass().getSimpleName());
        }
    }

    private static String enc(String v) {
        return URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    /** +1******4567 */
    public static String mask(String phone) {
        if (phone == null || phone.length() < 5) return "****";
        return phone.substring(0, 2) + "******" + phone.substring(phone.length() - 4);
    }

    /**
     * A phone number as E.164. US numbers: "(415) 555-0134", "4155550134", "14155550134" or
     * "+14155550134" all become "+14155550134". Returns null when it isn't a usable number.
     */
    public static String toE164(String countryCode, String phone) {
        if (phone == null) return null;
        String raw = phone.trim();
        String digits = raw.replaceAll("\\D", "");
        if (digits.isEmpty()) return null;
        if (raw.startsWith("+")) return digits.length() >= 8 && digits.length() <= 15 ? "+" + digits : null;
        String cc = countryCode == null || countryCode.isBlank() ? "1" : countryCode.replaceAll("\\D", "");
        if ("1".equals(cc)) {
            if (digits.length() == 11 && digits.startsWith("1")) digits = digits.substring(1);
            return digits.length() == 10 ? "+1" + digits : null;
        }
        String full = cc + digits;
        return full.length() >= 8 && full.length() <= 15 ? "+" + full : null;
    }
}
