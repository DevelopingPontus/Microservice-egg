package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.GeminiClient;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * Just-In-Time (JIT) Quota-Draining Auto-Explorer.
 * Stays idle during the day so 100% of daily quota is available for interactive use,
 * then wakes up right before daily quota reset (T_reset - spare * secondsPerCall)
 * to expand remaining UNEXPANDED concepts without wasting quota.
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
    private final LocalTime resetTimeUtc;
    private final int secondsPerCall;

    public AutoExploreScheduler(
            ConceptRepository repo,
            ConceptAiService aiService,
            GeminiClient gemini,
            @Value("${app.auto-explore.enabled:false}") boolean enabled,
            @Value("${app.auto-explore.batch-size:5}") int batchSize,
            @Value("${app.auto-explore.reserve-requests:20}") int reserveRequests,
            @Value("${app.auto-explore.reserve-tokens:10000}") int reserveTokens,
            @Value("${app.auto-explore.reset-time-utc:00:00}") String resetTimeUtc,
            @Value("${app.auto-explore.seconds-per-call:5}") int secondsPerCall) {
        this.repo = repo;
        this.aiService = aiService;
        this.gemini = gemini;
        this.enabled = enabled;
        this.batchSize = batchSize;
        this.reserveRequests = reserveRequests;
        this.reserveTokens = reserveTokens;
        this.resetTimeUtc = LocalTime.parse(resetTimeUtc);
        this.secondsPerCall = Math.max(1, secondsPerCall);
    }

    @Scheduled(fixedDelayString = "${app.auto-explore.interval-ms:60000}", initialDelay = 60000)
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
        if (!isInsideJitDrainWindow()) {
            log.debug("Auto-explore waiting for JIT drain window before daily reset ({} UTC).", resetTimeUtc);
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
                log.info("JIT auto-explore expanded concept #{} for model #{}", conceptId, modelId);
            } catch (RuntimeException e) {
                log.warn("JIT auto-explore stopping batch (likely quota/rate limit): {}", e.getMessage());
                break;
            }
        }
    }

    private boolean isInsideJitDrainWindow() {
        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        ZonedDateTime nextReset = now.with(resetTimeUtc);
        if (!nextReset.isAfter(now)) {
            nextReset = nextReset.plusDays(1);
        }
        long secondsUntilReset = Duration.between(now, nextReset).getSeconds();

        Integer remaining = gemini.getQuotaSnapshot().remainingRequests();
        int spare = (remaining != null) ? Math.max(0, remaining - reserveRequests) : batchSize;
        long secondsNeeded = (long) spare * secondsPerCall;

        return secondsUntilReset <= secondsNeeded;
    }
}
