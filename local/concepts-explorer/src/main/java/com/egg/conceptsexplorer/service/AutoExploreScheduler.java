package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiClient;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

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
 * Dual-track Background Auto-Explorer:
 * - Free track (primary client, e.g. Groq): runs automatically whenever rate limits allow.
 * - Paid track (Mistral): stays paused at 0 until you grant a token budget via POST /api/auto-explore/budget?tokens=N.
 */
@Component
public class AutoExploreScheduler {

    private static final Logger log = LoggerFactory.getLogger(AutoExploreScheduler.class);

    // Mistral 5 Flash pricing (USD per 1M tokens)
    private static final double MISTRAL_INPUT_USD_PER_M = 0.21;
    private static final double MISTRAL_CACHED_INPUT_USD_PER_M = 0.025;
    private static final double MISTRAL_OUTPUT_USD_PER_M = 0.60;

    public record AutoExploreStatus(
            boolean enabled,
            String mode,
            String freeModel,
            boolean freeHasSpareQuota,
            int freeExpandedThisSession,
            String paidModel,
            boolean paidConfigured,
            long paidRemainingTokenBudget,
            long paidSessionTokensUsed,
            double paidSessionCostUsd,
            int paidExpandedThisSession,
            boolean userRecentlyActive,
            Instant lastRunAt,
            String lastMessage
    ) {}

    private final ConceptRepository repo;
    private final ConceptAiService freeAiService;
    private final AiClient freeGemini;

    private final ConceptAiService paidAiService;
    private final AiClient paidGemini;

    private final boolean enabled;
    private final String mode;
    private final int batchSize;
    private final int paidBatchSize;
    private final LocalTime resetTimeUtc;
    private final int secondsPerCall;
    private final String seedConcept;

    private final AtomicInteger freeExpanded = new AtomicInteger(0);
    private final AtomicInteger paidExpanded = new AtomicInteger(0);
    private final AtomicLong paidRemainingTokenBudget = new AtomicLong(0);
    private final AtomicLong paidSessionTokensUsed = new AtomicLong(0);
    private final AtomicLong paidSessionMicroDollars = new AtomicLong(0);

    private volatile Instant lastRunAt = null;
    private volatile String lastMessage = "Idle";

    @org.springframework.beans.factory.annotation.Autowired
    public AutoExploreScheduler(
            ConceptRepository repo,
            ConceptAiService freeAiService,
            AiClient freeGemini,
            ObjectMapper objectMapper,
            @Value("${app.ai.mistral.base-url:https://api.mistral.ai/v1}") String mistralBaseUrl,
            @Value("${app.ai.mistral.api-key:}") String mistralApiKey,
            @Value("${app.ai.mistral.model:mistral-5-flash}") String mistralModel,
            @Value("${app.ai.mistral.reasoning-effort:low}") String mistralReasoningEffort,
            @Value("${app.ai.mistral.temperature:#{null}}") Double mistralTemperature,
            @Value("${app.auto-explore.enabled:false}") boolean enabled,
            @Value("${app.auto-explore.mode:jit}") String mode,
            @Value("${app.auto-explore.batch-size:3}") int batchSize,
            @Value("${app.auto-explore.paid-batch-size:20}") int paidBatchSize,
            @Value("${app.auto-explore.reset-time-utc:00:00}") String resetTimeUtc,
            @Value("${app.auto-explore.seconds-per-call:5}") int secondsPerCall,
            @Value("${app.auto-explore.seed-concept:DevOps}") String seedConcept) {
        this(
                repo,
                freeAiService,
                freeGemini,
                (mistralApiKey != null && !mistralApiKey.isBlank())
                        ? new AiClient(mistralBaseUrl, mistralApiKey, mistralModel, mistralReasoningEffort, mistralTemperature, objectMapper)
                        : null,
                enabled,
                mode,
                batchSize,
                paidBatchSize,
                resetTimeUtc,
                secondsPerCall,
                seedConcept
        );
    }

    private AutoExploreScheduler(
            ConceptRepository repo,
            ConceptAiService freeAiService,
            AiClient freeGemini,
            AiClient paidGemini,
            boolean enabled,
            String mode,
            int batchSize,
            int paidBatchSize,
            String resetTimeUtc,
            int secondsPerCall,
            String seedConcept) {
        this(
                repo,
                freeAiService,
                freeGemini,
                paidGemini != null ? new ConceptAiService(repo, paidGemini, new ConceptAiHelpers(repo, paidGemini)) : null,
                paidGemini,
                enabled,
                mode,
                batchSize,
                paidBatchSize,
                resetTimeUtc,
                secondsPerCall,
                seedConcept
        );
    }

    AutoExploreScheduler(
            ConceptRepository repo,
            ConceptAiService freeAiService,
            AiClient freeGemini,
            ConceptAiService paidAiService,
            AiClient paidGemini,
            boolean enabled,
            String mode,
            int batchSize,
            String resetTimeUtc,
            int secondsPerCall,
            String seedConcept) {
        this(repo, freeAiService, freeGemini, paidAiService, paidGemini,
                enabled, mode, batchSize, batchSize, resetTimeUtc, secondsPerCall, seedConcept);
    }

    AutoExploreScheduler(
            ConceptRepository repo,
            ConceptAiService freeAiService,
            AiClient freeGemini,
            ConceptAiService paidAiService,
            AiClient paidGemini,
            boolean enabled,
            String mode,
            int batchSize,
            int paidBatchSize,
            String resetTimeUtc,
            int secondsPerCall,
            String seedConcept) {
        this.repo = repo;
        this.freeAiService = freeAiService;
        this.freeGemini = freeGemini;
        this.paidAiService = paidAiService;
        this.paidGemini = paidGemini;
        this.enabled = enabled;
        this.mode = mode == null ? "jit" : mode.trim().toLowerCase(Locale.ROOT);
        this.batchSize = Math.max(1, batchSize);
        this.paidBatchSize = Math.max(1, paidBatchSize);
        this.resetTimeUtc = LocalTime.parse(resetTimeUtc);
        this.secondsPerCall = Math.max(1, secondsPerCall);
        this.seedConcept = seedConcept;

        if (paidGemini != null) {
            log.info("Paid Mistral client configured ({}) — awaiting token budget via POST /api/auto-explore/budget",
                    paidGemini.getModelName());
        }
    }

    public AutoExploreStatus setTokenBudget(long tokens) {
        if (paidAiService == null) {
            throw new IllegalStateException("Mistral API key (MISTRAL_AI_API_KEY) is not configured.");
        }
        long clamped = Math.max(0, tokens);
        paidRemainingTokenBudget.set(clamped);
        lastMessage = clamped == 0
                ? "Mistral paused: token budget set to 0"
                : "Mistral token budget set to " + clamped + " tokens";
        log.info("Auto-explore: {}", lastMessage);
        return getStatus();
    }

    public AutoExploreStatus getStatus() {
        return new AutoExploreStatus(
                enabled,
                mode,
                freeGemini.getModelName(),
                freeGemini.hasSpareQuota(),
                freeExpanded.get(),
                paidGemini != null ? paidGemini.getModelName() : null,
                paidAiService != null,
                paidRemainingTokenBudget.get(),
                paidSessionTokensUsed.get(),
                Math.round(paidSessionMicroDollars.get()) / 1_000_000.0,
                paidExpanded.get(),
                freeGemini.isUserRecentlyActive(Duration.ofSeconds(60)),
                lastRunAt,
                lastMessage
        );
    }

    @Scheduled(fixedDelayString = "${app.auto-explore.interval-ms:60000}", initialDelay = 15000)
    public void runBackgroundExplore() {
        if (!enabled) return;
        lastRunAt = Instant.now();

        if (freeGemini.isUserRecentlyActive(Duration.ofSeconds(60))) {
            lastMessage = "Paused: user was recently active";
            return;
        }

        // 1. Free track: runs automatically whenever limits allow
        if (freeGemini.hasSpareQuota() && isInsideRunWindow()) {
            runBatch("free", freeAiService, freeGemini, freeExpanded, batchSize, false);
        }

        // 2. Paid track (Mistral): runs only when given an explicit token budget
        if (paidAiService != null && paidRemainingTokenBudget.get() > 0 && paidGemini.hasSpareQuota()) {
            runBatch("mistral", paidAiService, paidGemini, paidExpanded, paidBatchSize, true);
        }
    }

    @Scheduled(fixedDelayString = "${app.auto-explore.paid-interval-ms:5000}", initialDelay = 10000)
    public void runPaidExplore() {
        if (!enabled || paidAiService == null || paidRemainingTokenBudget.get() <= 0) return;
        if (freeGemini.isUserRecentlyActive(Duration.ofSeconds(60)) || !paidGemini.hasSpareQuota()) return;
        lastRunAt = Instant.now();
        runBatch("mistral", paidAiService, paidGemini, paidExpanded, paidBatchSize, true);
    }

    private void runBatch(
            String label,
            ConceptAiService aiService,
            AiClient client,
            AtomicInteger counter,
            int maxSteps,
            boolean enforceTokenBudget) {
        int modelId = aiService.getActiveModelId();
        int dynamicBatchSize = client.effectiveBatchSize(maxSteps);

        for (int step = 0; step < dynamicBatchSize; step++) {
            if (freeGemini.isUserRecentlyActive(Duration.ofSeconds(60)) || !client.hasSpareQuota()) {
                break;
            }
            if (enforceTokenBudget && paidRemainingTokenBudget.get() <= 0) {
                break;
            }
            try {
                // Phase 0: bootstrap this model's own DAG from seedConcept (e.g. DevOps) if it has 0 expansions yet
                if (repo.countExpansionsForModel(modelId) == 0
                        && seedConcept != null && !seedConcept.isBlank()) {
                    Integer seedId = repo.searchConcepts(seedConcept, "name", 10, 0).stream()
                            .filter(c -> c.conceptName().equalsIgnoreCase(seedConcept.trim()))
                            .map(c -> c.conceptId())
                            .findFirst()
                            .orElse(null);
                    if (seedId == null) {
                        var created = aiService.resolveOrCreateConcepts(seedConcept);
                        recordUsageIfPaid(client, enforceTokenBudget);
                        seedId = created.isEmpty() ? null : created.get(0).conceptId();
                        if (enforceTokenBudget && paidRemainingTokenBudget.get() <= 0) {
                            break;
                        }
                    }
                    if (seedId != null) {
                        aiService.expandConcept(seedId);
                        recordUsageIfPaid(client, enforceTokenBudget);
                        int total = counter.incrementAndGet();
                        lastMessage = "[" + label + "] Seeded model #" + modelId + " DAG from '" + seedConcept + "' (#" + seedId + ")";
                        log.info("Auto-explore [{}] seeded model #{} DAG from '{}' (#{}, total: {}{})",
                                label, modelId, seedConcept, seedId, total,
                                enforceTokenBudget ? ", budget left: " + paidRemainingTokenBudget.get() : "");
                    }
                    continue;
                }

                // Phase 1 (DFS Down): expand newest unexpanded concept
                List<Integer> nextDown = repo.findUnexpandedConceptIdsForModel(modelId, 1);
                if (!nextDown.isEmpty()) {
                    int conceptId = nextDown.get(0);
                    aiService.expandConcept(conceptId);
                    recordUsageIfPaid(client, enforceTokenBudget);
                    int total = counter.incrementAndGet();
                    lastMessage = "[" + label + "] DFS-down expanded #" + conceptId + " (total: " + total + ")";
                    log.info("Auto-explore [{}] DFS-down #{} for model #{} (total: {}{})",
                            label, conceptId, modelId, total,
                            enforceTokenBudget ? ", budget left: " + paidRemainingTokenBudget.get() : "");
                    continue;
                }

                // Phase 2 (Expand Peak Up): expand a top concept upward
                var nextPeak = repo.findNextPeakToExpandUp(modelId);
                if (nextPeak.isPresent()) {
                    int peakId = nextPeak.get();
                    aiService.expandParents(peakId);
                    recordUsageIfPaid(client, enforceTokenBudget);
                    int total = counter.incrementAndGet();
                    lastMessage = "[" + label + "] Expanded peak #" + peakId + " upward (total: " + total + ")";
                    log.info("Auto-explore [{}] expanded peak #{} upward for model #{} (total: {}{})",
                            label, peakId, modelId, total,
                            enforceTokenBudget ? ", budget left: " + paidRemainingTokenBudget.get() : "");
                    continue;
                }

                lastMessage = "[" + label + "] All concepts fully explored for model #" + modelId;
                break;
            } catch (RuntimeException e) {
                lastMessage = "[" + label + "] Stopped batch: " + e.getMessage();
                log.warn("Auto-explore [{}] stopping batch: {}", label, e.getMessage());
                break;
            }
        }
    }

    private void recordUsageIfPaid(AiClient client, boolean enforceTokenBudget) {
        if (!enforceTokenBudget) return;
        long used = client.getLastCallTokens();
        if (used <= 0) return;
        paidSessionTokensUsed.addAndGet(used);
        paidRemainingTokenBudget.updateAndGet(cur -> Math.max(0, cur - used));

        long prompt = client.getLastCallPromptTokens();
        long cached = Math.min(prompt, client.getLastCallCachedTokens());
        long uncached = Math.max(0, prompt - cached);
        long completion = client.getLastCallCompletionTokens();
        double callCostUsd = (uncached * MISTRAL_INPUT_USD_PER_M
                + cached * MISTRAL_CACHED_INPUT_USD_PER_M
                + completion * MISTRAL_OUTPUT_USD_PER_M) / 1_000_000.0;
        long totalMicros = paidSessionMicroDollars.addAndGet(Math.round(callCostUsd * 1_000_000.0));
        log.info("Mistral spend: +${} this call | session total: ${} ({} tokens)",
                String.format(Locale.ROOT, "%.5f", callCostUsd),
                String.format(Locale.ROOT, "%.5f", totalMicros / 1_000_000.0),
                paidSessionTokensUsed.get());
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

        Integer remaining = freeGemini.getQuotaSnapshot().remainingRequests();
        int spare = (remaining != null) ? Math.max(0, remaining) : batchSize;
        long secondsNeeded = (long) spare * secondsPerCall;

        return secondsUntilReset <= secondsNeeded;
    }
}
