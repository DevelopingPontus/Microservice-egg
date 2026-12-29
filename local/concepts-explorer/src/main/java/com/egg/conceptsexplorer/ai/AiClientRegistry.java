package com.egg.conceptsexplorer.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Single registry owning all configured AiClient instances (free + optional paid)
 * so AutoExploreScheduler and ConceptAuditService can route calls uniformly.
 */
@Component
public class AiClientRegistry {

    private static final Logger log = LoggerFactory.getLogger(AiClientRegistry.class);

    public record RegisteredClient(String label, AiClient client, boolean paid) {}

    private final AiClient freeClient;
    private final AiClient paidClient;
    private final List<RegisteredClient> registeredClients;

    public AiClientRegistry(
            AiClient freeClient,
            ObjectMapper objectMapper,
            @Value("${app.ai.mistral.base-url:https://api.mistral.ai/v1}") String mistralBaseUrl,
            @Value("${app.ai.mistral.api-key:}") String mistralApiKey,
            @Value("${app.ai.mistral.model:mistral-5-flash}") String mistralModel,
            @Value("${app.ai.mistral.reasoning-effort:low}") String mistralReasoningEffort,
            @Value("${app.ai.mistral.temperature:#{null}}") Double mistralTemperature) {
        this.freeClient = freeClient;
        List<RegisteredClient> list = new ArrayList<>();
        list.add(new RegisteredClient("free", freeClient, false));

        if (mistralApiKey != null && !mistralApiKey.isBlank()) {
            this.paidClient = new AiClient(
                    mistralBaseUrl, mistralApiKey, mistralModel, mistralReasoningEffort, mistralTemperature, objectMapper);
            list.add(new RegisteredClient("mistral", this.paidClient, true));
            log.info("Registered paid Mistral client ({})", mistralModel);
        } else {
            this.paidClient = null;
        }
        this.registeredClients = List.copyOf(list);
    }

    public AiClient getFreeClient() {
        return freeClient;
    }

    public Optional<AiClient> getPaidClient() {
        return Optional.ofNullable(paidClient);
    }

    public List<RegisteredClient> getRegisteredClients() {
        return registeredClients;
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
