package com.vela.marketing;

import java.util.*;

/**
 * The text and WhatsApp services a business can connect, and the fields each needs. Screens build their forms
 * from this list, so a new service only needs adding here and in ProviderSender.
 */
public final class ProviderCatalog {

    private ProviderCatalog() {
    }

    /** One field on the form. Secret fields are stored encrypted and shown only as "saved …1234". */
    public record Field(String key, String label, String help, boolean secret, boolean required, String placeholder,
                        boolean multiline, String defaultValue) {
        Map<String, Object> json() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", key);
            m.put("label", label);
            m.put("help", help);
            m.put("secret", secret);
            m.put("required", required);
            m.put("placeholder", placeholder);
            m.put("multiline", multiline);
            m.put("defaultValue", defaultValue);
            return m;
        }
    }

    /** adminOnly: only the Vela Muse admin may set it up (it calls any web address). */
    public record Provider(String code, Channel channel, String name, String description, boolean adminOnly, List<Field> fields) {
        Map<String, Object> json() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("code", code);
            m.put("channel", channel.name());
            m.put("name", name);
            m.put("description", description);
            m.put("adminOnly", adminOnly);
            m.put("fields", fields.stream().map(Field::json).toList());
            return m;
        }

        Optional<Field> field(String key) {
            return fields.stream().filter(f -> f.key().equals(key)).findFirst();
        }
    }

    static final String PARAMS_HELP = "The template's variables in order, separated by commas. Use firstName, businessName, message or bookLink.";
    static final String GENERIC_BODY = "{\"to\":\"{{to}}\",\"message\":\"{{message}}\"}";

    private static Field text(String key, String label, String help, boolean required, String placeholder) {
        return new Field(key, label, help, false, required, placeholder, false, null);
    }

    private static Field secret(String key, String label, String help) {
        return new Field(key, label, help, true, true, null, false, null);
    }

    private static List<Field> generic() {
        return List.of(
                text("url", "Web address (https)", "Where the service receives messages.", true, "https://api.example.com/send"),
                new Field("format", "Body format", "JSON or FORM.", false, false, "JSON", false, "JSON"),
                new Field("bodyTemplate", "Body", "Use {{to}} for the number (+15551234567) and {{message}} for the text.",
                        false, true, null, true, GENERIC_BODY),
                new Field("authHeader", "Key header name", "For example Authorization or X-API-Key.", false, false, "Authorization", false, "Authorization"),
                new Field("authValue", "Key header value", "For example: Bearer abc123", true, false, null, false, null));
    }

    public static final List<Provider> ALL = List.of(
            new Provider("TWILIO", Channel.SMS, "Twilio",
                    "Texts through your Twilio account. US numbers need A2P 10DLC registration in Twilio.", false, List.of(
                    text("accountSid", "Account SID", "Starts with AC.", true, "AC…"),
                    secret("authToken", "Auth token", "From the Twilio console."),
                    text("messagingServiceSid", "Messaging service SID", "Recommended (starts with MG). Or fill in the from number.", false, "MG…"),
                    text("fromNumber", "From number", "Your Twilio number, like +15551234567.", false, "+15551234567"))),
            new Provider("GENERIC_HTTP", Channel.SMS, "Other text service",
                    "Any text service with a web API (for example Plivo, Vonage, Telnyx or MSG91).", true, generic()),
            new Provider("META_CLOUD", Channel.WHATSAPP, "WhatsApp Cloud API (Meta)",
                    "WhatsApp Business through Meta. Marketing messages must use a template Meta approved.", false, List.of(
                    text("phoneNumberId", "Phone number ID", "From WhatsApp Manager > API setup.", true, "1234567890"),
                    secret("accessToken", "Access token", "A permanent system user token."),
                    text("templateName", "Template name", "An approved marketing template.", true, "salon_offer"),
                    new Field("templateLanguage", "Template language", "Like en_US.", false, true, "en_US", false, "en_US"),
                    new Field("templateParams", "Template variables", PARAMS_HELP, false, false, "firstName,message", false, "firstName,message"))),
            new Provider("TWILIO", Channel.WHATSAPP, "Twilio WhatsApp",
                    "WhatsApp through Twilio. Marketing messages must use an approved content template.", false, List.of(
                    text("accountSid", "Account SID", "Starts with AC.", true, "AC…"),
                    secret("authToken", "Auth token", "From the Twilio console."),
                    text("fromNumber", "WhatsApp sender number", "Like +15551234567.", true, "+15551234567"),
                    text("contentSid", "Content template SID", "Starts with HX. Needed for messages outside a 24-hour chat.", false, "HX…"),
                    new Field("templateParams", "Template variables", PARAMS_HELP, false, false, "firstName,message", false, "firstName,message"))),
            new Provider("GENERIC_HTTP", Channel.WHATSAPP, "Other WhatsApp service",
                    "Any WhatsApp provider with a web API (for example Gupshup, Interakt or WATI).", true, generic()));

    public static Optional<Provider> find(Channel channel, String code) {
        return ALL.stream().filter(p -> p.channel() == channel && p.code().equalsIgnoreCase(code == null ? "" : code)).findFirst();
    }

    public static List<Map<String, Object>> json(Channel channel, boolean admin) {
        return ALL.stream().filter(p -> p.channel() == channel && (admin || !p.adminOnly())).map(Provider::json).toList();
    }
}
