package com.vela.service.impl;

import com.vela.entity.AiProviderConfig;
import com.vela.exception.AiProviderException;
import com.vela.model.request.AiConfigUpdateRequest;
import com.vela.model.request.AiEvaluateRequest;
import com.vela.model.request.AiTestRequest;
import com.vela.model.response.AiConfigResponse;
import com.vela.repository.AiProviderConfigRepository;
import com.vela.security.AccessRules;
import com.vela.service.AiService;
import com.vela.service.ConsultationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * Server-side proxy for Gemini / OpenAI. The app never sees an API key:
 * keys come from secrets.properties (GEMINI_API_KEY / OPENAI_API_KEY) or are set by an admin.
 */
@Slf4j
@Service
public class AiServiceImpl implements AiService {

    private static final String GEMINI = "gemini";
    private static final String OPENAI = "openai";

    private final AiProviderConfigRepository repository;
    private final JsonMapper json;
    private final String serverGeminiKey;
    private final String serverOpenAiKey;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private final AccessRules accessRules;

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.vela.billing.BillingService billing;

    private final ConsultationService consultationService;

    public AiServiceImpl(AiProviderConfigRepository repository,
                         AccessRules accessRules,
                         ConsultationService consultationService,
                         ObjectProvider<JsonMapper> jsonMapper,
                         @Value("${ai.gemini.api-key:}") String serverGeminiKey,
                         @Value("${ai.openai.api-key:}") String serverOpenAiKey) {
        this.repository = repository;
        this.accessRules = accessRules;
        this.consultationService = consultationService;
        this.json =jsonMapper.getIfAvailable(() -> JsonMapper.builder().build());
        this.serverGeminiKey = serverGeminiKey == null ? "" : serverGeminiKey.trim();
        this.serverOpenAiKey = serverOpenAiKey == null ? "" : serverOpenAiKey.trim();
    }

    // ------------------------------------------------------------------ config

    private AiProviderConfig loadConfig() {
        return repository.findById(AiProviderConfig.SINGLETON_ID)
                .orElseGet(() -> AiProviderConfig.builder().id(AiProviderConfig.SINGLETON_ID).build());
    }

    @Override
    @Transactional(readOnly = true)
    public AiConfigResponse getConfig() {
        return toResponse(loadConfig());
    }

    @Override
    @Transactional
    public AiConfigResponse updateConfig(AiConfigUpdateRequest req) {
        AiProviderConfig cfg = loadConfig();
        if (req.getProvider() != null) cfg.setProvider(normalizeProvider(req.getProvider()));
        if (notBlank(req.getGeminiModel())) cfg.setGeminiModel(req.getGeminiModel().trim());
        if (notBlank(req.getOpenAiModel())) cfg.setOpenAiModel(req.getOpenAiModel().trim());
        if (req.getMultimodalEnabled() != null) cfg.setMultimodalEnabled(req.getMultimodalEnabled());
        if (req.getAiEnabled() != null) cfg.setAiEnabled(req.getAiEnabled());
        if (req.getDisabledSalonIds() != null) {
            cfg.setAiDisabledSalons(req.getDisabledSalonIds().stream().filter(java.util.Objects::nonNull).distinct()
                    .map(String::valueOf).collect(java.util.stream.Collectors.joining(",")));
        }

        if (req.isClearGeminiKey()) cfg.setGeminiApiKey(null);
        else if (notBlank(req.getGeminiApiKey())) cfg.setGeminiApiKey(req.getGeminiApiKey().trim());

        if (req.isClearOpenAiKey()) cfg.setOpenAiApiKey(null);
        else if (notBlank(req.getOpenAiApiKey())) cfg.setOpenAiApiKey(req.getOpenAiApiKey().trim());

        return toResponse(repository.save(cfg));
    }

    private AiConfigResponse toResponse(AiProviderConfig cfg) {
        return AiConfigResponse.builder()
                .provider(cfg.getProvider())
                .geminiModel(cfg.getGeminiModel())
                .openAiModel(cfg.getOpenAiModel())
                .multimodalEnabled(Boolean.TRUE.equals(cfg.getMultimodalEnabled()))
                .hasGeminiKey(!geminiKey(cfg).isEmpty())
                .hasOpenAiKey(!openAiKey(cfg).isEmpty())
                .geminiKeySource(keySource(cfg.getGeminiApiKey(), serverGeminiKey))
                .openAiKeySource(keySource(cfg.getOpenAiApiKey(), serverOpenAiKey))
                .aiEnabled(!Boolean.FALSE.equals(cfg.getAiEnabled()))
                .disabledSalonIds(disabledSalons(cfg))
                .build();
    }

    private static List<Long> disabledSalons(AiProviderConfig cfg) {
        if (!notBlank(cfg.getAiDisabledSalons())) return List.of();
        List<Long> out = new java.util.ArrayList<>();
        for (String part : cfg.getAiDisabledSalons().split(",")) {
            try {
                out.add(Long.valueOf(part.trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    /**
     * Whether the consultation AI can run for this salon, and if not why: ADMIN_OFF (switched off for
     * everyone), SALON_OFF (switched off for this salon) or NO_KEY (no API key). Staff then write the
     * analysis themselves.
     */
    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> status(Long salonId) {
        AiProviderConfig cfg = loadConfig();
        Long salon = salonId != null ? salonId : accessRules.current().getSalonId();
        String reason = null;
        String message = null;
        if (Boolean.FALSE.equals(cfg.getAiEnabled())) {
            reason = "ADMIN_OFF";
            message = "The AI analysis is switched off. Write the analysis yourself.";
        } else if (salon != null && disabledSalons(cfg).contains(salon)) {
            reason = "SALON_OFF";
            message = "The AI analysis is switched off for this salon. Write the analysis yourself.";
        } else if ((GEMINI.equals(cfg.getProvider()) ? geminiKey(cfg) : openAiKey(cfg)).isEmpty()) {
            reason = "NO_KEY";
            message = "No AI key has been added yet. Write the analysis yourself, or ask an admin to add a key.";
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", reason == null);
        m.put("reason", reason);
        m.put("message", message);
        m.put("provider", cfg.getProvider());
        return m;
    }

    private String geminiKey(AiProviderConfig cfg) {
        return notBlank(cfg.getGeminiApiKey()) ? cfg.getGeminiApiKey().trim() : serverGeminiKey;
    }

    private String openAiKey(AiProviderConfig cfg) {
        return notBlank(cfg.getOpenAiApiKey()) ? cfg.getOpenAiApiKey().trim() : serverOpenAiKey;
    }

    private static String keySource(String adminKey, String serverKey) {
        if (notBlank(adminKey)) return "admin";
        if (notBlank(serverKey)) return "server";
        return "none";
    }

    // ------------------------------------------------------------------ test

    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> testConnection(AiTestRequest req) {
        AiProviderConfig cfg = loadConfig();
        String provider = req.getProvider() != null ? normalizeProvider(req.getProvider()) : cfg.getProvider();
        String model = notBlank(req.getModel()) ? req.getModel().trim()
                : (GEMINI.equals(provider) ? cfg.getGeminiModel() : cfg.getOpenAiModel());
        String key = notBlank(req.getApiKey()) ? req.getApiKey().trim()
                : (GEMINI.equals(provider) ? geminiKey(cfg) : openAiKey(cfg));

        Map<String, Object> result = new LinkedHashMap<>();
        if (key.isEmpty()) {
            result.put("success", false);
            result.put("message", "No API key configured for " + label(provider) + ".");
            return result;
        }

        long start = System.currentTimeMillis();
        try {
            String prompt = "Ping: respond with \"PONG\" in plain text";
            if (GEMINI.equals(provider)) callGemini(key, model, prompt, List.of(), false, Duration.ofSeconds(15));
            else callOpenAi(key, model, prompt, List.of(), false, Duration.ofSeconds(15));
            result.put("success", true);
            result.put("message", "Connected to " + label(provider) + " (" + model + ") in "
                    + (System.currentTimeMillis() - start) + "ms");
        } catch (AiProviderException e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    // ------------------------------------------------------------------ evaluate

    @Override
    @Transactional(readOnly = true)
    public Map<String, Object> evaluateConsultation(AiEvaluateRequest req) {
        // Students run the AI on their own saved draft (counted against the salon's daily limit),
        // then send the finished consultation for approval. After that only the supervisor changes it.
        var caller = accessRules.current();
        billing.requireFeature(caller, "AI_ANALYSIS");
        if (AccessRules.isStudentOnly(caller)
                && !consultationService.studentMayRunAi(req.getConsultationId(), caller.getUserId())) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Save this consultation first. Once it is sent for approval only your supervisor can change the results.");
        }
        Map<String, Object> st = status(req.getSalonId());
        if (!Boolean.TRUE.equals(st.get("enabled")) && !"NO_KEY".equals(st.get("reason"))) {
            throw new AiProviderException(String.valueOf(st.get("message")));
        }
        AiProviderConfig cfg = loadConfig();
        boolean gemini = GEMINI.equals(cfg.getProvider());
        String key = gemini ? geminiKey(cfg) : openAiKey(cfg);
        if (key.isEmpty()) {
            throw new AiProviderException("AI is not configured: no " + label(cfg.getProvider())
                    + " API key on the server. Ask an admin to add one.");
        }

        // Photos only leave our server when the admin enabled image analysis AND the client consented.
        List<String> images = Boolean.TRUE.equals(cfg.getMultimodalEnabled()) && req.isPhotoConsent() && req.getImages() != null
                ? req.getImages().stream().filter(AiServiceImpl::notBlank).limit(3).toList()
                : List.of();

        String text = gemini
                ? callGemini(key, cfg.getGeminiModel(), req.getPrompt(), images, true, Duration.ofSeconds(90))
                : callOpenAi(key, cfg.getOpenAiModel(), req.getPrompt(), images, true, Duration.ofSeconds(90));

        return parseJsonObject(text);
    }

    // ------------------------------------------------------------------ providers

    private String callGemini(String key, String model, String prompt, List<String> images,
                              boolean jsonOutput, Duration timeout) {
        List<Map<String, Object>> parts = new ArrayList<>();
        for (String img : images) {
            parts.add(Map.of("inline_data", Map.of("mime_type", "image/jpeg", "data", img)));
        }
        parts.add(Map.of("text", prompt));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("contents", List.of(Map.of("parts", parts)));
        if (jsonOutput) {
            payload.put("generationConfig", Map.of(
                    "responseMimeType", "application/json",
                    "temperature", 0.2,
                    "thinkingConfig", Map.of("thinkingBudget", 0)));
        }

        String url = "https://generativelanguage.googleapis.com/v1beta/models/"
                + URLEncoder.encode(model, StandardCharsets.UTF_8) + ":generateContent";
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", key) // header, not URL, so the key never lands in logs
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
                .build();

        Map<String, Object> body = send(request, "Gemini");
        Object textNode = dig(body, "candidates", 0, "content", "parts", 0, "text");
        if (textNode == null) throw new AiProviderException("Gemini response format unrecognized.");
        return textNode.toString();
    }

    private String callOpenAi(String key, String model, String prompt, List<String> images,
                              boolean jsonOutput, Duration timeout) {
        List<Map<String, Object>> content = new ArrayList<>();
        content.add(Map.of("type", "text", "text", prompt));
        for (String img : images) {
            content.add(Map.of("type", "image_url", "image_url", Map.of("url", "data:image/jpeg;base64," + img)));
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("messages", List.of(Map.of("role", "user", "content", content)));
        payload.put("temperature", 0.2);
        if (jsonOutput) payload.put("response_format", Map.of("type", "json_object"));
        else payload.put("max_tokens", 5);

        HttpRequest request = HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/chat/completions"))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + key)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)))
                .build();

        Map<String, Object> body = send(request, "OpenAI");
        Object textNode = dig(body, "choices", 0, "message", "content");
        if (textNode == null) throw new AiProviderException("OpenAI response format unrecognized.");
        return textNode.toString();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> send(HttpRequest request, String providerLabel) {
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.net.http.HttpTimeoutException e) {
            throw new AiProviderException(providerLabel + " did not respond in time. Please try again.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiProviderException(providerLabel + " request was interrupted.");
        } catch (java.io.IOException e) {
            throw new AiProviderException("Could not reach " + providerLabel + ": " + e.getMessage());
        }

        Map<String, Object> body;
        try {
            body = json.readValue(response.body(), Map.class);
        } catch (JacksonException e) {
            body = Map.of();
        }

        if (response.statusCode() / 100 != 2) {
            Object msg = dig(body, "error", "message");
            log.warn("{} returned HTTP {}: {}", providerLabel, response.statusCode(), msg);
            throw new AiProviderException(providerLabel + ": "
                    + (msg != null ? msg : "HTTP " + response.statusCode()));
        }
        return body;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseJsonObject(String raw) {
        String cleaned = raw.trim();
        if (cleaned.startsWith("```json")) cleaned = cleaned.substring(7);
        else if (cleaned.startsWith("```")) cleaned = cleaned.substring(3);
        if (cleaned.endsWith("```")) cleaned = cleaned.substring(0, cleaned.length() - 3);
        try {
            return json.readValue(cleaned.trim(), Map.class);
        } catch (JacksonException e) {
            throw new AiProviderException("AI returned a response that was not valid JSON.");
        }
    }

    /** Walks nested maps/lists: dig(body, "choices", 0, "message"). Returns null if any step is missing. */
    private static Object dig(Object node, Object... path) {
        Object cur = node;
        for (Object step : path) {
            if (step instanceof String k && cur instanceof Map<?, ?> m) cur = m.get(k);
            else if (step instanceof Integer i && cur instanceof List<?> l && i < l.size()) cur = l.get(i);
            else return null;
            if (cur == null) return null;
        }
        return cur;
    }

    private static String normalizeProvider(String p) {
        String v = p.trim().toLowerCase(Locale.ROOT);
        if (v.equals(GEMINI) || v.equals(OPENAI)) return v;
        throw new IllegalArgumentException("Unknown AI provider: " + p + " (use 'gemini' or 'openai')");
    }

    private static String label(String provider) {
        return OPENAI.equals(provider) ? "OpenAI" : "Gemini";
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
