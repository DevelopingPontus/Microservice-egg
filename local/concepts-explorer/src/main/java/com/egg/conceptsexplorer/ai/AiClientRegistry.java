package com.egg.conceptsexplorer.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.Optional;

/**
 * Holds both the primary free AiClient (e.g. Groq) and the optional paid AiClient (Mistral)
 * so AutoExploreScheduler and ConceptAuditService can route calls to the exact model/provider
 * that generated a given DAG.
 */
@Component
public class AiClientRegistry {

    private static final Logger log = LoggerFactory.getLogger(AiClientRegistry.class);

    private final AiClient freeClient;
    private final AiClient paidClient;

    public AiClientRegistry(
            AiClient freeClient,
            ObjectMapper objectMapper,
            @Value("${app.ai.mistral.base-url:https://api.mistral.ai/v1}") String mistralBaseUrl,
            @Value("${app.ai.mistral.api-key:}") String mistralApiKey,
            @Value("${app.ai.mistral.model:mistral-5-flash}") String mistralModel,
            @Value("${app.ai.mistral.reasoning-effort:low}") String mistralReasoningEffort,
            @Value("${app.ai.mistral.temperature:#{null}}") Double mistralTemperature) {
        this.freeClient = freeClient;
        if (mistralApiKey != null && !mistralApiKey.isBlank()) {
            this.paidClient = new AiClient(
                    mistralBaseUrl, mistralApiKey, mistralModel, mistralReasoningEffort, mistralTemperature, objectMapper);
            log.info("Registered paid Mistral client ({})", mistralModel);
        } else {
            this.paidClient = null;
        }
    }

    public AiClient getFreeClient() {
        return freeClient;
    }

    public Optional<AiClient> getPaidClient() {
        return Optional.ofNullable(paidClient);
    }

    public AiClient getClientForProvider(String provider) {
        if ("mistral".equalsIgnoreCase(provider)) {
            if (paidClient == null) {
                throw new IllegalStateException("Mistral API key (MISTRAL_AI_API_KEY) is not configured.");
            }
            return paidClient;
        }
        return freeClient;
    }
}
