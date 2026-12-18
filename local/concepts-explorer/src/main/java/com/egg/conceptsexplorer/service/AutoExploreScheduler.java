package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.GeminiClient;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Background explorer that gradually expands UNEXPANDED concepts using spare API quota
 * while reserving a buffer for interactive use and pausing whenever the user is actively exploring.
 */
@Component
public class AutoExploreScheduler {

    private static final Logger log = LoggerFactory.getLogger(AutoExploreScheduler.class);

    private final ConceptRepository repo;
    private final ConceptAiService aiService;
    private final GeminiClient gemini;

    private final boolean enabled;
    private final int batchSize;
    private final int reserveRequests;
    private final int reserveTokens;

    public AutoExploreScheduler(
            ConceptRepository repo,
            ConceptAiService aiService,
            GeminiClient gemini,
            @Value("${app.auto-explore.enabled:false}") boolean enabled,
            @Value("${app.auto-explore.batch-size:3}") int batchSize,
            @Value("${app.auto-explore.reserve-requests:20}") int reserveRequests,
            @Value("${app.auto-explore.reserve-tokens:10000}") int reserveTokens) {
        this.repo = repo;
        this.aiService = aiService;
        this.gemini = gemini;
        this.enabled = enabled;
        this.batchSize = batchSize;
        this.reserveRequests = reserveRequests;
        this.reserveTokens = reserveTokens;
    }

    @Scheduled(fixedDelayString = "${app.auto-explore.interval-ms:300000}", initialDelay = 60000)
    public void runBackgroundExplore() {
        if (!enabled) return;
        if (gemini.isUserRecentlyActive(Duration.ofSeconds(60))) {
            log.debug("Auto-explore paused: user was recently active.");
            return;
        }
        if (!gemini.hasSpareQuota(reserveRequests, reserveTokens)) {
            log.info("Auto-explore paused: remaining quota is within interactive reserve.");
            return;
        }

        int modelId = aiService.getActiveModelId();
        List<Integer> pending = repo.findUnexpandedConceptIdsForModel(modelId, batchSize);
        if (pending.isEmpty()) return;

        for (int conceptId : pending) {
            if (gemini.isUserRecentlyActive(Duration.ofSeconds(60))
                    || !gemini.hasSpareQuota(reserveRequests, reserveTokens)) {
                break;
            }
            try {
                aiService.expandConcept(conceptId);
                log.info("Auto-explore expanded concept #{} for model #{}", conceptId, modelId);
            } catch (RuntimeException e) {
                log.warn("Auto-explore stopping batch (likely quota/rate limit): {}", e.getMessage());
                break;
            }
        }
    }
}
