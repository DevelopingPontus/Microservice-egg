package com.egg.conceptsexplorer.ai;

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
public class GeminiClient {

    private static final Set<Integer> RETRYABLE_STATUS = Set.of(429, 500, 502, 503, 504);

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final String reasoningEffort;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    private volatile QuotaSnapshot lastQuota = new QuotaSnapshot(null, null, null, null, null);
    private volatile java.time.Instant lastInteractiveCallAt = java.time.Instant.EPOCH;

    public record QuotaSnapshot(
            Integer remainingRequests,
            Integer remainingTokens,
            String resetRequests,
            String resetTokens,
            java.time.Instant updatedAt
    ) {}

    public GeminiClient(
            @Value("${app.ai.base-url}") String baseUrl,
            @Value("${app.ai.api-key}") String apiKey,
            @Value("${app.ai.model}") String model,
            @Value("${app.ai.reasoning-effort:low}") String reasoningEffort,
            ObjectMapper objectMapper) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.apiKey = apiKey;
        this.model = model;
        this.reasoningEffort = reasoningEffort;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    public String getModelName() {
        return model;
    }

    public QuotaSnapshot getQuotaSnapshot() {
        return lastQuota;
    }

    public void markInteractiveActivity() {
        this.lastInteractiveCallAt = java.time.Instant.now();
    }

    public boolean isUserRecentlyActive(Duration window) {
        return java.time.Instant.now().minus(window).isBefore(lastInteractiveCallAt);
    }

    public boolean hasSpareQuota(int reserveRequests, int reserveTokens) {
        QuotaSnapshot q = lastQuota;
        if (q.remainingRequests() != null && q.remainingRequests() <= reserveRequests) return false;
        if (q.remainingTokens() != null && q.remainingTokens() <= reserveTokens) return false;
        return true;
    }

    public String getProvider() {
        String lower = baseUrl.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("groq")) return "groq";
        if (lower.contains("googleapis")) return "gemini";
        if (lower.contains("localhost") || lower.contains("127.0.0.1")) return "lm-studio";
        if (lower.contains("openrouter")) return "openrouter";
        return "openai-compatible";
    }

    public <T> T callStructured(
            String systemPrompt,
            String userPrompt,
            String schemaName,
            Map<String, Object> jsonSchema,
            Class<T> responseType) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("GEMINI_API_KEY is not configured.");
        }

        java.util.LinkedHashMap<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("model", model);
        body.put("max_completion_tokens", 2048);
        if (reasoningEffort != null && !reasoningEffort.isBlank()) {
            body.put("reasoning_effort", reasoningEffort);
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
            String content = root.path("choices").get(0).path("message").path("content").asString();
            return objectMapper.readValue(content, responseType);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to call Gemini API", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling Gemini API", e);
        }
    }

    private void captureRateLimitHeaders(HttpResponse<String> response) {
        var h = response.headers();
        Integer remReq = parseIntHeader(h.firstValue("x-ratelimit-remaining-requests").orElse(null));
        Integer remTok = parseIntHeader(h.firstValue("x-ratelimit-remaining-tokens").orElse(null));
        String resetReq = h.firstValue("x-ratelimit-reset-requests").orElse(null);
        String resetTok = h.firstValue("x-ratelimit-reset-tokens").orElse(null);
        if (remReq != null || remTok != null || resetReq != null || resetTok != null) {
            this.lastQuota = new QuotaSnapshot(remReq, remTok, resetReq, resetTok, java.time.Instant.now());
        }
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
