package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiClient;
import com.egg.conceptsexplorer.ai.AiClientRegistry;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
 * Dual-track Background Auto-Explorer:
 * - Free track (primary client, e.g. Groq): runs automatically whenever rate limits allow.
 * - Paid track (Mistral): stays paused at 0 until you grant a token budget via POST /api/auto-explore/budget?tokens=N.
 */
@Component
public class AutoExploreScheduler {

    private static final Logger log = LoggerFactory.getLogger(AutoExploreScheduler.class);
    private static final Duration USER_ACTIVITY_COOLDOWN = Duration.ofSeconds(60);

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

    private record Track(
            String label,
            ConceptAiService aiService,
            AiClient client,
            AtomicInteger expanded,
            int maxSteps,
            boolean paid
    ) {}

    private final ConceptRepository repo;
    private final Track freeTrack;
    private final Track paidTrack;

    private final boolean enabled;
    private final String mode;
    private final LocalTime resetTimeUtc;
    private final int secondsPerCall;
    private final String seedConcept;

    private final AtomicLong paidRemainingTokenBudget = new AtomicLong(0);
    private final AtomicLong paidSessionTokensUsed = new AtomicLong(0);
    private final AtomicLong paidSessionMicroDollars = new AtomicLong(0);

    private volatile Instant lastRunAt = null;
    private volatile String lastMessage = "Idle";

    @Autowired
    public AutoExploreScheduler(
            ConceptRepository repo,
            ConceptAiService freeAiService,
            AiClientRegistry clientRegistry,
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
                clientRegistry.getFreeClient(),
                clientRegistry.getPaidClient()
                        .map(paid -> new ConceptAiService(repo, paid, new ConceptAiHelpers(repo, paid)))
                        .orElse(null),
                clientRegistry.getPaidClient().orElse(null),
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
            AiClient freeClient,
            ConceptAiService paidAiService,
            AiClient paidClient,
            boolean enabled,
            String mode,
            int batchSize,
            int paidBatchSize,
            String resetTimeUtc,
            int secondsPerCall,
            String seedConcept) {
        this.repo = repo;
        this.freeTrack = new Track("free", freeAiService, freeClient, new AtomicInteger(0), Math.max(1, batchSize), false);
        this.paidTrack = (paidAiService != null && paidClient != null)
                ? new Track("mistral", paidAiService, paidClient, new AtomicInteger(0), Math.max(1, paidBatchSize), true)
                : null;
        this.enabled = enabled;
        this.mode = mode == null ? "jit" : mode.trim().toLowerCase(Locale.ROOT);
        this.resetTimeUtc = LocalTime.parse(resetTimeUtc);
        this.secondsPerCall = Math.max(1, secondsPerCall);
        this.seedConcept = seedConcept;

        if (this.paidTrack != null) {
            log.info("Paid Mistral client configured ({}) — awaiting token budget via POST /api/auto-explore/budget",
                    paidClient.getModelName());
        }
    }

    public AutoExploreStatus setTokenBudget(long tokens) {
        if (paidTrack == null) {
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
                freeTrack.client().getModelName(),
                freeTrack.client().hasSpareQuota(),
                freeTrack.expanded().get(),
                paidTrack != null ? paidTrack.client().getModelName() : null,
                paidTrack != null,
                paidRemainingTokenBudget.get(),
                paidSessionTokensUsed.get(),
                Math.round(paidSessionMicroDollars.get()) / 1_000_000.0,
                paidTrack != null ? paidTrack.expanded().get() : 0,
                isUserRecentlyActive(),
                lastRunAt,
                lastMessage
        );
    }

    @Scheduled(fixedDelayString = "${app.auto-explore.interval-ms:60000}", initialDelay = 15000)
    public void runBackgroundExplore() {
        if (!enabled) return;
        lastRunAt = Instant.now();

        if (isUserRecentlyActive()) {
            lastMessage = "Paused: user was recently active";
            return;
        }
        if (freeTrack.client().hasSpareQuota() && isInsideRunWindow()) {
            runBatch(freeTrack);
        }
    }

    @Scheduled(fixedDelayString = "${app.auto-explore.paid-interval-ms:5000}", initialDelay = 10000)
    public void runPaidExplore() {
        if (!enabled || paidTrack == null || paidRemainingTokenBudget.get() <= 0) return;
        if (isUserRecentlyActive() || !paidTrack.client().hasSpareQuota()) return;
        lastRunAt = Instant.now();
        runBatch(paidTrack);
    }

    private void runBatch(Track track) {
        int modelId = track.aiService().getActiveModelId();
        int dynamicBatchSize = track.client().effectiveBatchSize(track.maxSteps());

        for (int step = 0; step < dynamicBatchSize; step++) {
            if (!canContinueStep(track)) break;
            try {
                if (!executeNextStep(track, modelId)) {
                    lastMessage = "[" + track.label() + "] All concepts fully explored for model #" + modelId;
                    break;
                }
            } catch (RuntimeException e) {
                lastMessage = "[" + track.label() + "] Stopped batch: " + e.getMessage();
                log.warn("Auto-explore [{}] stopping batch: {}", track.label(), e.getMessage());
                break;
            }
        }
    }

    private boolean canContinueStep(Track track) {
        if (isUserRecentlyActive() || !track.client().hasSpareQuota()) return false;
        return !track.paid() || paidRemainingTokenBudget.get() > 0;
    }

    private boolean executeNextStep(Track track, int modelId) {
        if (repo.countExpansionsForModel(modelId) == 0 && seedConcept != null && !seedConcept.isBlank()) {
            return seedModelDag(track, modelId);
        }

        // Phase 1 (DFS Down): expand newest unexpanded concept
        List<Integer> nextDown = repo.findUnexpandedConceptIdsForModel(modelId, 1);
        if (!nextDown.isEmpty()) {
            int conceptId = nextDown.get(0);
            track.aiService().expandConcept(conceptId);
            recordStep(track, "DFS-down #" + conceptId + " for model #" + modelId);
            return true;
        }

        // Phase 2 (Expand Peak Up): expand a top concept upward
        var nextPeak = repo.findNextPeakToExpandUp(modelId);
        if (nextPeak.isPresent()) {
            int peakId = nextPeak.get();
            track.aiService().expandParents(peakId);
            recordStep(track, "expanded peak #" + peakId + " upward for model #" + modelId);
            return true;
        }

        return false;
    }

    private boolean seedModelDag(Track track, int modelId) {
        String seedSlug = seedConcept.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        Integer seedId = repo.findByConceptSlug(seedSlug).stream()
                .map(c -> c.conceptId())
                .findFirst()
                .orElse(null);

        if (seedId == null) {
            var created = track.aiService().resolveOrCreateConcepts(seedConcept);
            recordUsageIfPaid(track);
            seedId = created.isEmpty() ? null : created.get(0).conceptId();
            if (track.paid() && paidRemainingTokenBudget.get() <= 0) {
                return false;
            }
        }
        if (seedId != null) {
            track.aiService().expandConcept(seedId);
            recordStep(track, "seeded model #" + modelId + " DAG from '" + seedConcept + "' (#" + seedId + ")");
        }
        return true;
    }

    private void recordStep(Track track, String summary) {
        recordUsageIfPaid(track);
        int total = track.expanded().incrementAndGet();
        lastMessage = "[" + track.label() + "] " + summary + " (total: " + total + ")";
        log.info("Auto-explore [{}] {} (total: {}{})",
                track.label(), summary, total,
                track.paid() ? ", budget left: " + paidRemainingTokenBudget.get() : "");
    }

    private void recordUsageIfPaid(Track track) {
        if (!track.paid()) return;
        AiClient client = track.client();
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

    private boolean isUserRecentlyActive() {
        return freeTrack.client().isUserRecentlyActive(USER_ACTIVITY_COOLDOWN);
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

        Integer remaining = freeTrack.client().getQuotaSnapshot().remainingRequests();
        int spare = (remaining != null) ? Math.max(0, remaining) : freeTrack.maxSteps();
        long secondsNeeded = (long) spare * secondsPerCall;

        return secondsUntilReset <= secondsNeeded;
    }
}
