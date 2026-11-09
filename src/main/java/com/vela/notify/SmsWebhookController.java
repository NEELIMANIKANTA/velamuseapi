package com.vela.notify;

import com.vela.entity.User;
import com.vela.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/**
 * Twilio calls this when someone replies to one of our texts. A STOP-type reply turns off every
 * text option for that number in VELA too (Twilio already blocks further texts at its end).
 * <p>
 * Only genuine Twilio requests are accepted: the X-Twilio-Signature header must match the
 * configured public URL of this endpoint ({@code TWILIO_WEBHOOK_URL}). Without that setting the
 * endpoint refuses everything.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/public/sms")
public class SmsWebhookController {

    static final Set<String> STOP_WORDS = Set.of("STOP", "STOPALL", "UNSUBSCRIBE", "CANCEL", "END", "QUIT", "REVOKE", "OPTOUT");

    private final SmsSender sms;
    private final UserRepository users;
    private final String webhookUrl;

    public SmsWebhookController(SmsSender sms, UserRepository users,
                                @Value("${vela.sms.twilio.webhook-url:}") String webhookUrl) {
        this.sms = sms;
        this.users = users;
        this.webhookUrl = webhookUrl == null ? "" : webhookUrl.trim();
    }

    @PostMapping(value = "/inbound", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE, produces = MediaType.APPLICATION_XML_VALUE)
    @Transactional
    public ResponseEntity<String> inbound(HttpServletRequest request) {
        if (webhookUrl.isEmpty() || sms.authToken().isEmpty()) return ResponseEntity.status(403).build();
        Map<String, String> params = new TreeMap<>();
        request.getParameterMap().forEach((k, v) -> params.put(k, v.length > 0 ? v[0] : ""));
        if (!validSignature(sms.authToken(), webhookUrl, params, request.getHeader("X-Twilio-Signature"))) {
            log.warn("Rejected an SMS webhook call with a bad signature");
            return ResponseEntity.status(403).build();
        }
        String word = params.getOrDefault("Body", "").trim().toUpperCase(Locale.ROOT);
        String from = params.get("From");
        if (STOP_WORDS.contains(word) && from != null) {
            int n = optOut(from);
            log.info("Opt-out by text from {}: {} account(s) updated", SmsSender.mask(from), n);
        }
        // Empty reply: Twilio's own STOP/HELP replies already went out.
        return ResponseEntity.ok("<?xml version=\"1.0\" encoding=\"UTF-8\"?><Response></Response>");
    }

    int optOut(String fromE164) {
        String ten = fromE164.startsWith("+1") && fromE164.length() == 12 ? fromE164.substring(2) : null;
        List<String> forms = new ArrayList<>(List.of(fromE164));
        if (ten != null) {
            forms.add(ten);
            forms.add("1" + ten);
            forms.add("(" + ten.substring(0, 3) + ") " + ten.substring(3, 6) + "-" + ten.substring(6));
            forms.add(ten.substring(0, 3) + "-" + ten.substring(3, 6) + "-" + ten.substring(6));
        }
        int n = 0;
        for (User u : users.findByPhoneIn(forms)) {
            if (!fromE164.equals(SmsSender.toE164(u.getCountryCode(), u.getPhone()))) continue;
            u.setSmsReminders(false);
            u.setSmsOffers(false);
            users.save(u);
            n++;
        }
        return n;
    }

    /** Twilio's scheme: base64(HMAC-SHA1(authToken, url + each param name and value, sorted by name)). */
    static boolean validSignature(String authToken, String url, Map<String, String> sortedParams, String header) {
        if (header == null || header.isBlank()) return false;
        try {
            StringBuilder data = new StringBuilder(url);
            new TreeMap<>(sortedParams).forEach((k, v) -> data.append(k).append(v));
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(authToken.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            String expected = Base64.getEncoder().encodeToString(mac.doFinal(data.toString().getBytes(StandardCharsets.UTF_8)));
            return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), header.trim().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return false;
        }
    }
}
