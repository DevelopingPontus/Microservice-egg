package com.egg.conceptsexplorer.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

@Component
public class AiClient {

    private static final Logger log = LoggerFactory.getLogger(AiClient.class);
    private static final Set<Integer> RETRYABLE_STATUS = Set.of(429, 500, 502, 503, 504);

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final String reasoningEffort;
    private final Double temperature;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private static final Duration FALLBACK_QUOTA_TTL = Duration.ofMinutes(15);
    private static final Duration MAX_QUOTA_TTL = Duration.ofMinutes(15);

    private volatile QuotaSnapshot lastQuota = new QuotaSnapshot(null, null, null, null, null, null, null, null);
    private volatile java.time.Instant lastInteractiveCallAt = java.time.Instant.EPOCH;
    private final java.util.concurrent.atomic.AtomicLong totalTokensUsed = new java.util.concurrent.atomic.AtomicLong(0);
    private volatile long lastCallTokens = 0;
    private volatile long lastCallPromptTokens = 0;
    private volatile long lastCallCachedTokens = 0;
    private volatile long lastCallCompletionTokens = 0;

    public record QuotaSnapshot(
            Integer limitRequests,
            Integer remainingRequests,
            Integer limitTokens,
            Integer remainingTokens,
            String resetRequests,
            String resetTokens,
            Integer retryAfterSeconds,
            java.time.Instant updatedAt
    ) {}

    @org.springframework.beans.factory.annotation.Autowired
    public AiClient(
            @Value("${app.ai.base-url}") String baseUrl,
            @Value("${app.ai.api-key}") String apiKey,
            @Value("${app.ai.model}") String model,
            @Value("${app.ai.reasoning-effort:low}") String reasoningEffort,
            @Value("${app.ai.temperature:#{null}}") Double temperature,
            ObjectMapper objectMapper) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.reasoningEffort = reasoningEffort;
        this.temperature = temperature;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    public AiClient(
            String baseUrl,
            String apiKey,
            String model,
            String reasoningEffort,
            ObjectMapper objectMapper) {
        this(baseUrl, apiKey, model, reasoningEffort, null, objectMapper);
    }

    public String getModelName() {
        return model;
    }

    public java.util.Optional<Double> getTemperature() {
        return java.util.Optional.ofNullable(temperature);
    }

    /**
     * Canonical model name for DB tracking, independent of provider routing tags
     * (e.g. "openai/gpt-oss-120b:free" -> "openai/gpt-oss-120b").
     * When an explicit temperature is configured, appends "@t=<val>" so different
     * temperature runs get separate DAGs for side-by-side comparison.
     */
    public String getCanonicalModelName() {
        return normalizeModelName(model, temperature);
    }

    public static String normalizeModelName(String rawModel) {
        return normalizeModelName(rawModel, null);
    }

    public static String normalizeModelName(String rawModel, Double temperature) {
        if (rawModel == null) return "";
        String trimmed = rawModel.trim();
        int colon = trimmed.indexOf(':');
        String base = colon > 0 ? trimmed.substring(0, colon) : trimmed;
        if (temperature == null) {
            return base;
        }
        String tStr = (temperature == Math.floor(temperature))
                ? String.valueOf(temperature.intValue())
                : String.valueOf(temperature);
        return base + "@t=" + tStr;
    }

    public QuotaSnapshot getQuotaSnapshot() {
        return lastQuota;
    }

    public long getTotalTokensUsed() {
        return totalTokensUsed.get();
    }

    public long getLastCallTokens() {
        return lastCallTokens;
    }

    public long getLastCallPromptTokens() {
        return lastCallPromptTokens;
    }

    public long getLastCallCachedTokens() {
        return lastCallCachedTokens;
    }

    public long getLastCallCompletionTokens() {
        return lastCallCompletionTokens;
    }

    public void markInteractiveActivity() {
        this.lastInteractiveCallAt = java.time.Instant.now();
    }

    public boolean isUserRecentlyActive(Duration window) {
        return java.time.Instant.now().minus(window).isBefore(lastInteractiveCallAt);
    }

    public boolean hasSpareQuota() {
        return hasSpareQuota(lastQuota, java.time.Instant.now());
    }

    /**
     * Evaluates whether quota is available based on the provider's last rate-limit headers,
     * automatically expiring stale snapshots once the provider's reset window (or fallback TTL) has elapsed.
     */
    public static boolean hasSpareQuota(QuotaSnapshot q, java.time.Instant now) {
        if (q == null || q.updatedAt() == null) {
            return true;
        }
        if (q.retryAfterSeconds() != null && q.retryAfterSeconds() > 0) {
            if (now.isBefore(q.updatedAt().plusSeconds(q.retryAfterSeconds()))) {
                return false;
            }
        }
        if (q.remainingRequests() != null && !isLimitExpired(q.updatedAt(), q.resetRequests(), now)) {
            if (q.remainingRequests() <= 0) {
                return false;
            }
        }
        if (q.remainingTokens() != null && !isLimitExpired(q.updatedAt(), q.resetTokens(), now)) {
            if (q.remainingTokens() <= 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Caps the configured batch size to the live remaining requests reported by the provider.
     */
    public int effectiveBatchSize(int configuredBatchSize) {
        QuotaSnapshot q = lastQuota;
        if (q == null || q.updatedAt() == null || q.remainingRequests() == null) {
            return Math.max(1, configuredBatchSize);
        }
        if (isLimitExpired(q.updatedAt(), q.resetRequests(), java.time.Instant.now())) {
            return Math.max(1, configuredBatchSize);
        }
        return Math.min(Math.max(1, configuredBatchSize), Math.max(0, q.remainingRequests()));
    }

    static boolean isLimitExpired(java.time.Instant updatedAt, String resetHeader, java.time.Instant now) {
        Duration ttl = parseResetDuration(resetHeader);
        if (ttl == null) {
            ttl = FALLBACK_QUOTA_TTL;
        } else if (ttl.compareTo(MAX_QUOTA_TTL) > 0) {
            // Rolling 24h windows (e.g. Groq "24h0m0s") drip capacity back continuously;
            // cap the pause so we re-probe periodically instead of sleeping 24h.
            ttl = MAX_QUOTA_TTL;
        }
        return !now.isBefore(updatedAt.plus(ttl));
    }

    /**
     * Parses provider reset headers like "24m12.5s", "1h2m3s", "600ms", "45s", or plain seconds "30".
     */
    public static Duration parseResetDuration(String header) {
        if (header == null || header.isBlank()) return null;
        String s = header.trim().toLowerCase(java.util.Locale.ROOT);
        try {
            // Plain integer or decimal seconds (e.g. "30" or "12.5")
            if (s.matches("^\\d+(\\.\\d+)?$")) {
                long ms = (long) Math.ceil(Double.parseDouble(s) * 1000.0);
                return Duration.ofMillis(Math.max(1, ms));
            }
            var matcher = java.util.regex.Pattern.compile("(\\d+(?:\\.\\d+)?)(ms|h|m|s)").matcher(s);
            long totalMs = 0;
            boolean matched = false;
            while (matcher.find()) {
                matched = true;
                double val = Double.parseDouble(matcher.group(1));
                switch (matcher.group(2)) {
                    case "h" -> totalMs += (long) Math.ceil(val * 3_600_000.0);
                    case "m" -> totalMs += (long) Math.ceil(val * 60_000.0);
                    case "s" -> totalMs += (long) Math.ceil(val * 1_000.0);
                    case "ms" -> totalMs += (long) Math.ceil(val);
                }
            }
            return matched ? Duration.ofMillis(Math.max(1, totalMs)) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public String getProvider() {
        String lower = baseUrl.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("groq")) return "groq";
        if (lower.contains("mistral")) return "mistral";
        if (lower.contains("googleapis")) return "gemini";
        if (lower.contains("localhost") || lower.contains("127.0.0.1")) return "lm-studio";
        if (lower.contains("openrouter")) return "openrouter";
        return "openai-compatible";
    }

    /**
     * Returns true for pay-as-you-go providers (e.g. Mistral, paid OpenRouter, OpenAI)
     * so auto-explore defaults to budgeted mode (0 until granted) instead of running freely.
     */
    public boolean isPaidProvider() {
        String provider = getProvider();
        if ("groq".equals(provider) || "lm-studio".equals(provider) || "gemini".equals(provider)) {
            return false;
        }
        if ("openrouter".equals(provider) && model != null && model.trim().endsWith(":free")) {
            return false;
        }
        return true;
    }

    public <T> T callStructured(
            PromptTemplates.PromptPair prompt,
            String schemaName,
            Class<T> responseType) {
        return callStructured(prompt.system(), prompt.user(), schemaName, responseType);
    }

    public <T> T callStructured(
            String systemPrompt,
            String userPrompt,
            String schemaName,
            Class<T> responseType) {
        return callStructured(systemPrompt, userPrompt, schemaName, JsonSchemas.fromRecord(responseType), responseType);
    }

    public <T> T callStructured(
            String systemPrompt,
            String userPrompt,
            String schemaName,
            Map<String, Object> jsonSchema,
            Class<T> responseType) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("AI API key is not configured.");
        }

        boolean isMistral = "mistral".equals(getProvider());
        java.util.LinkedHashMap<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("model", model);
        body.put(isMistral ? "max_tokens" : "max_completion_tokens", isMistral ? 4096 : 2048);
        if (reasoningEffort != null && !reasoningEffort.isBlank()) {
            body.put("reasoning_effort", reasoningEffort);
        }
        if (temperature != null) {
            body.put("temperature", temperature);
        }
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)
        ));
        body.put("response_format", Map.of(
                "type", "json_schema",
                "json_schema", Map.of(
                        "name", schemaName,
                        "strict", true,
                        "schema", jsonSchema
                )
        ));

        try {
            String requestJson = objectMapper.writeValueAsString(body);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/chat/completions"))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(requestJson))
                    .build();

            HttpResponse<String> response = sendWithRetry(request);
            captureRateLimitHeaders(response);
            if (response.statusCode() != 200) {
                throw new IllegalStateException("AI API error (" + response.statusCode() + "): " + response.body());
            }

            JsonNode root = objectMapper.readTree(response.body());
            JsonNode usage = root.path("usage");
            long tokens = usage.path("total_tokens").asLong(0);
            this.lastCallTokens = tokens;
            this.lastCallPromptTokens = usage.path("prompt_tokens").asLong(0);
            this.lastCallCachedTokens = usage.path("prompt_tokens_details").path("cached_tokens").asLong(0);
            this.lastCallCompletionTokens = usage.path("completion_tokens").asLong(0);
            if (tokens > 0) {
                this.totalTokensUsed.addAndGet(tokens);
            }
            if (isMistral) {
                log.info("Mistral response usage={}", usage);
            }
            JsonNode contentNode = root.path("choices").get(0).path("message").path("content");
            String content = extractMessageContent(contentNode);
            return objectMapper.readValue(content, responseType);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to call AI API", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling AI API", e);
        }
    }

    static String extractMessageContent(JsonNode contentNode) {
        if (contentNode == null || contentNode.isMissingNode() || contentNode.isNull()) {
            throw new IllegalStateException("AI response contained empty message content");
        }
        if (contentNode.isString()) {
            return contentNode.asString();
        }
        if (contentNode.isArray()) {
            // Reasoning models (e.g. Mistral 5 Flash) return an array of content parts:
            // [{"type":"thinking",...}, {"type":"text","text":"{...json...}"}]
            for (JsonNode part : contentNode) {
                if ("text".equals(part.path("type").asString("")) && part.has("text")) {
                    return part.path("text").asString();
                }
            }
            for (JsonNode part : contentNode) {
                if (part.has("text") && part.get("text").isString()) {
                    return part.get("text").asString();
                }
                if (part.has("content") && part.get("content").isString()) {
                    return part.get("content").asString();
                }
            }
        }
        String preview = contentNode.toString();
        if (preview.length() > 300) preview = preview.substring(0, 300) + "...";
        throw new IllegalStateException("Unsupported AI message content (" + contentNode.getNodeType() + "): " + preview);
    }

    private void captureRateLimitHeaders(HttpResponse<String> response) {
        var h = response.headers();
        Integer limReq = firstIntHeader(h, "x-ratelimit-limit-requests", "x-ratelimit-limit-req-minute");
        Integer remReq = firstIntHeader(h, "x-ratelimit-remaining-requests", "x-ratelimit-remaining-req-minute");
        Integer limTok = firstIntHeader(h, "x-ratelimit-limit-tokens", "x-ratelimit-limit-tokens-minute");
        Integer remTok = firstIntHeader(h, "x-ratelimit-remaining-tokens", "x-ratelimit-remaining-tokens-minute");
        String resetReq = h.firstValue("x-ratelimit-reset-requests").orElse(null);
        String resetTok = h.firstValue("x-ratelimit-reset-tokens").orElse(null);
        // Mistral per-minute headers reset every 60s even when no reset header is sent
        if (resetReq == null && h.firstValue("x-ratelimit-remaining-req-minute").isPresent()) {
            resetReq = "60s";
        }
        if (resetTok == null && h.firstValue("x-ratelimit-remaining-tokens-minute").isPresent()) {
            resetTok = "60s";
        }
        Integer retryAfter = parseIntHeader(h.firstValue("retry-after").orElse(null));
        if (limReq != null || remReq != null || limTok != null || remTok != null
                || resetReq != null || resetTok != null || retryAfter != null) {
            this.lastQuota = new QuotaSnapshot(
                    limReq, remReq, limTok, remTok, resetReq, resetTok, retryAfter, java.time.Instant.now());
        }
    }

    private static Integer firstIntHeader(java.net.http.HttpHeaders headers, String... names) {
        for (String name : names) {
            Integer val = parseIntHeader(headers.firstValue(name).orElse(null));
            if (val != null) return val;
        }
        return null;
    }

    private static Integer parseIntHeader(String val) {
        if (val == null || val.isBlank()) return null;
        try {
            return Integer.parseInt(val.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private HttpResponse<String> sendWithRetry(HttpRequest request) throws IOException, InterruptedException {
        int maxRetries = 3;
        long baseBackoffMs = 500;
        for (int attempt = 1; attempt <= maxRetries; attempt++) {
            try {
                HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (!RETRYABLE_STATUS.contains(response.statusCode()) || attempt == maxRetries) {
                    return response;
                }
            } catch (java.net.http.HttpTimeoutException e) {
                if (attempt == maxRetries) {
                    throw e;
                }
            }
            long jitter = ThreadLocalRandom.current().nextLong(0, 250);
            Thread.sleep((baseBackoffMs * (1L << (attempt - 1))) + jitter);
        }
        throw new IOException("Unreachable retry state");
    }
}
