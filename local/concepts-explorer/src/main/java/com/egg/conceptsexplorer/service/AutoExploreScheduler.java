package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.GeminiClient;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Background Auto-Explorer with two modes:
 * - "immediate": starts expanding right away while the app is running (respecting interactive pause & quota reserve).
 * - "jit": stays idle until T_reset - (spare * secondsPerCall) to drain leftover quota right before daily UTC reset.
 */
@Component
public class AutoExploreScheduler {

    private static final Logger log = LoggerFactory.getLogger(AutoExploreScheduler.class);

    public record AutoExploreStatus(
            boolean enabled,
            String mode,
            boolean paidProvider,
            boolean insideRunWindow,
            boolean userRecentlyActive,
            boolean hasSpareQuota,
            long remainingTokenBudget,
            long sessionTokensUsed,
            int totalExpandedThisSession,
            Instant lastRunAt,
            String lastMessage
    ) {}

    private final ConceptRepository repo;
    private final ConceptAiService aiService;
    private final GeminiClient gemini;

    private final boolean enabled;
    private final String mode;
    private final int batchSize;
    private final LocalTime resetTimeUtc;
    private final int secondsPerCall;
    private final String seedConcept;

    private final AtomicInteger totalExpanded = new AtomicInteger(0);
    private final AtomicLong remainingTokenBudget;
    private final AtomicLong sessionTokensUsed = new AtomicLong(0);
    private volatile Instant lastRunAt = null;
    private volatile String lastMessage = "Idle";

    public AutoExploreScheduler(
            ConceptRepository repo,
            ConceptAiService aiService,
            GeminiClient gemini,
            @Value("${app.auto-explore.enabled:false}") boolean enabled,
            @Value("${app.auto-explore.mode:jit}") String mode,
            @Value("${app.auto-explore.batch-size:3}") int batchSize,
            @Value("${app.auto-explore.token-budget:auto}") String initialTokenBudget,
            @Value("${app.auto-explore.reset-time-utc:00:00}") String resetTimeUtc,
            @Value("${app.auto-explore.seconds-per-call:5}") int secondsPerCall,
            @Value("${app.auto-explore.seed-concept:DevOps}") String seedConcept) {
        this.repo = repo;
        this.aiService = aiService;
        this.gemini = gemini;
        this.enabled = enabled;
        this.mode = mode == null ? "jit" : mode.trim().toLowerCase(Locale.ROOT);
        this.batchSize = Math.max(1, batchSize);
        long resolvedBudget = resolveInitialBudget(initialTokenBudget, gemini.isPaidProvider());
        this.remainingTokenBudget = new AtomicLong(resolvedBudget);
        this.resetTimeUtc = LocalTime.parse(resetTimeUtc);
        this.secondsPerCall = Math.max(1, secondsPerCall);
        this.seedConcept = seedConcept;
    }

    private static long resolveInitialBudget(String raw, boolean paidProvider) {
        if (raw == null || raw.isBlank() || "auto".equalsIgnoreCase(raw.trim())) {
            // Free APIs run automatically (-1); paid APIs stay paused (0) until given a budget
            return paidProvider ? 0L : -1L;
        }
        return Long.parseLong(raw.trim());
    }

    public AutoExploreStatus setTokenBudget(long tokens) {
        remainingTokenBudget.set(tokens);
        lastMessage = tokens == 0
                ? "Paused: token budget set to 0"
                : (tokens < 0 ? "Token budget set to unlimited" : "Token budget set to " + tokens + " tokens");
        log.info("Auto-explore: {}", lastMessage);
        return getStatus();
    }

    public AutoExploreStatus getStatus() {
        return new AutoExploreStatus(
                enabled,
                mode,
                gemini.isPaidProvider(),
                isInsideRunWindow(),
                gemini.isUserRecentlyActive(Duration.ofSeconds(60)),
                gemini.hasSpareQuota(),
                remainingTokenBudget.get(),
                sessionTokensUsed.get(),
                totalExpanded.get(),
                lastRunAt,
                lastMessage
        );
    }

    private boolean hasTokenBudget() {
        long budget = remainingTokenBudget.get();
        return budget < 0 || budget > 0;
    }

    private void recordTokenUsage() {
        long used = gemini.getLastCallTokens();
        if (used <= 0) return;
        sessionTokensUsed.addAndGet(used);
        remainingTokenBudget.updateAndGet(cur -> cur < 0 ? cur : Math.max(0, cur - used));
    }

    @Scheduled(fixedDelayString = "${app.auto-explore.interval-ms:60000}", initialDelay = 15000)
    public void runBackgroundExplore() {
        if (!enabled) return;
        lastRunAt = Instant.now();

        if (!hasTokenBudget()) {
            lastMessage = "Paused: token budget exhausted (POST /api/auto-explore/budget?tokens=N to run)";
            return;
        }
        if (gemini.isUserRecentlyActive(Duration.ofSeconds(60))) {
            lastMessage = "Paused: user was recently active";
            return;
        }
        if (!gemini.hasSpareQuota()) {
            lastMessage = "Paused: API quota exhausted, waiting for reset";
            log.info("Auto-explore paused: API quota exhausted, waiting for reset.");
            return;
        }
        if (!isInsideRunWindow()) {
            lastMessage = "Waiting for JIT drain window before " + resetTimeUtc + " UTC";
            return;
        }

        int modelId = aiService.getActiveModelId();
        int dynamicBatchSize = gemini.effectiveBatchSize(batchSize);
        int expandedInBatch = 0;

        for (int step = 0; step < dynamicBatchSize; step++) {
            if (!hasTokenBudget()
                    || gemini.isUserRecentlyActive(Duration.ofSeconds(60))
                    || !gemini.hasSpareQuota()) {
                break;
            }
            try {
                // Phase 0 (Bootstrap empty DB): if no concepts exist at all, ask AI to resolve the seed concept
                if (repo.searchConcepts("", "name", 1, 0).isEmpty()
                        && seedConcept != null && !seedConcept.isBlank()) {
                    aiService.resolveOrCreateConcepts(seedConcept);
                    recordTokenUsage();
                    expandedInBatch++;
                    lastMessage = "Bootstrapped empty DB with seed concept: " + seedConcept;
                    log.info("Auto-explore bootstrapped empty DB with seed concept '{}' (budget left: {})",
                            seedConcept, remainingTokenBudget.get());
                    continue;
                }

                // Phase 1 (DFS Down): drill down newest unexpanded concept until LEAFs are reached
                List<Integer> nextDown = repo.findUnexpandedConceptIdsForModel(modelId, 1);
                if (!nextDown.isEmpty()) {
                    int conceptId = nextDown.get(0);
                    aiService.expandConcept(conceptId);
                    recordTokenUsage();
                    expandedInBatch++;
                    int total = totalExpanded.incrementAndGet();
                    lastMessage = "DFS-down expanded concept #" + conceptId + " (session total: " + total + ")";
                    log.info("Auto-explore ({}) DFS-down concept #{} for model #{} (total: {}, budget left: {})",
                            mode, conceptId, modelId, total, remainingTokenBudget.get());
                    continue;
                }

                // Phase 2 (Expand Peak Up): all downward nodes done -> expand a top concept upward
                var nextPeak = repo.findNextPeakToExpandUp(modelId);
                if (nextPeak.isPresent()) {
                    int peakId = nextPeak.get();
                    aiService.expandParents(peakId);
                    recordTokenUsage();
                    expandedInBatch++;
                    int total = totalExpanded.incrementAndGet();
                    lastMessage = "Expanded peak #" + peakId + " upward (session total: " + total + ")";
                    log.info("Auto-explore ({}) expanded peak #{} upward for model #{} (total: {}, budget left: {})",
                            mode, peakId, modelId, total, remainingTokenBudget.get());
                    continue;
                }

                lastMessage = "All concepts fully explored down to LEAFs and up to ROOTs for model #" + modelId;
                break;
            } catch (RuntimeException e) {
                lastMessage = "Stopped batch: " + e.getMessage();
                log.warn("Auto-explore stopping batch (likely quota/rate limit): {}", e.getMessage());
                break;
            }
        }
        if (expandedInBatch > 0) {
            lastMessage = "Completed batch of " + expandedInBatch + " (session total: " + totalExpanded.get() + ")";
        }
    }

    private boolean isInsideRunWindow() {
        if ("immediate".equals(mode) || "always".equals(mode)) {
            return true;
        }
        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        ZonedDateTime nextReset = now.with(resetTimeUtc);
        if (!nextReset.isAfter(now)) {
            nextReset = nextReset.plusDays(1);
        }
        long secondsUntilReset = Duration.between(now, nextReset).getSeconds();

        Integer remaining = gemini.getQuotaSnapshot().remainingRequests();
        int spare = (remaining != null) ? Math.max(0, remaining) : batchSize;
        long secondsNeeded = (long) spare * secondsPerCall;

        return secondsUntilReset <= secondsNeeded;
    }
}
