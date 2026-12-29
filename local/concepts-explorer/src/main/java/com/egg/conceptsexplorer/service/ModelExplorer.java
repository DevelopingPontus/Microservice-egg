package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiClient;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 * Per-model background exploration worker.
 * Owns one model's AiClient, ConceptAiService, token budget, USD cost tracking,
 * session counters, and DFS/peak-upward step execution.
 */
public class ModelExplorer {

    private static final Logger log = LoggerFactory.getLogger(ModelExplorer.class);

    public record Pricing(double inputUsdPerM, double cachedInputUsdPerM, double outputUsdPerM) {
        public static final Pricing FREE = new Pricing(0.0, 0.0, 0.0);
        public static final Pricing MISTRAL_5_FLASH = new Pricing(0.21, 0.025, 0.60);

        public double costUsd(long promptTokens, long cachedTokens, long completionTokens) {
            long cached = Math.min(Math.max(0, promptTokens), Math.max(0, cachedTokens));
            long uncached = Math.max(0, promptTokens - cached);
            return (uncached * inputUsdPerM
                    + cached * cachedInputUsdPerM
                    + Math.max(0, completionTokens) * outputUsdPerM) / 1_000_000.0;
        }
    }

    public record Status(
            String label,
            String model,
            boolean paid,
            boolean hasSpareQuota,
            int expandedThisSession,
            long remainingTokenBudget,
            long sessionTokensUsed,
            double sessionCostUsd,
            Instant lastRunAt,
            String lastMessage
    ) {}

    private final String label;
    private final ConceptRepository repo;
    private final ConceptAiService aiService;
    private final AiClient client;
    private final int maxBatchSize;
    private final boolean paid;
    private final Pricing pricing;
    private final String seedConcept;

    private final AtomicInteger expanded = new AtomicInteger(0);
    private final AtomicLong remainingTokenBudget = new AtomicLong(0);
    private final AtomicLong sessionTokensUsed = new AtomicLong(0);
    private final AtomicLong sessionMicroDollars = new AtomicLong(0);

    private volatile Instant lastRunAt = null;
    private volatile String lastMessage = "Idle";

    public ModelExplorer(
            String label,
            ConceptRepository repo,
            ConceptAiService aiService,
            AiClient client,
            int maxBatchSize,
            boolean paid,
            Pricing pricing,
            String seedConcept) {
        this.label = label;
        this.repo = repo;
        this.aiService = aiService;
        this.client = client;
        this.maxBatchSize = Math.max(1, maxBatchSize);
        this.paid = paid;
        this.pricing = pricing != null ? pricing : Pricing.FREE;
        this.seedConcept = seedConcept;

        if (paid) {
            log.info("Paid {} explorer configured ({}) — awaiting token budget via POST /api/auto-explore/budget",
                    label, client.getModelName());
        }
    }

    public String getLabel() {
        return label;
    }

    public AiClient getClient() {
        return client;
    }

    public boolean isPaid() {
        return paid;
    }

    public int getMaxBatchSize() {
        return maxBatchSize;
    }

    public long getRemainingTokenBudget() {
        return remainingTokenBudget.get();
    }

    public long getSessionTokensUsed() {
        return sessionTokensUsed.get();
    }

    public double getSessionCostUsd() {
        return Math.round(sessionMicroDollars.get()) / 1_000_000.0;
    }

    public int getExpandedCount() {
        return expanded.get();
    }

    public Instant getLastRunAt() {
        return lastRunAt;
    }

    public String getLastMessage() {
        return lastMessage;
    }

    public String setTokenBudget(long tokens) {
        long clamped = Math.max(0, tokens);
        remainingTokenBudget.set(clamped);
        lastMessage = clamped == 0
                ? label + " paused: token budget set to 0"
                : label + " token budget set to " + clamped + " tokens";
        log.info("Auto-explore: {}", lastMessage);
        return lastMessage;
    }

    public boolean isReadyToRun() {
        if (!client.hasSpareQuota()) return false;
        return !paid || remainingTokenBudget.get() > 0;
    }

    public Status getStatus() {
        return new Status(
                label,
                client.getModelName(),
                paid,
                client.hasSpareQuota(),
                expanded.get(),
                remainingTokenBudget.get(),
                sessionTokensUsed.get(),
                getSessionCostUsd(),
                lastRunAt,
                lastMessage
        );
    }

    public void runBatch(BooleanSupplier shouldPause) {
        lastRunAt = Instant.now();
        int modelId = aiService.getActiveModelId();
        int dynamicBatchSize = client.effectiveBatchSize(maxBatchSize);

        for (int step = 0; step < dynamicBatchSize; step++) {
            if (shouldPause.getAsBoolean() || !isReadyToRun()) break;
            try {
                if (!executeNextStep(modelId)) {
                    lastMessage = "[" + label + "] All concepts fully explored for model #" + modelId;
                    break;
                }
            } catch (RuntimeException e) {
                lastMessage = "[" + label + "] Stopped batch: " + e.getMessage();
                log.warn("Auto-explore [{}] stopping batch: {}", label, e.getMessage());
                break;
            }
        }
    }

    private boolean executeNextStep(int modelId) {
        if (repo.countExpansionsForModel(modelId) == 0 && seedConcept != null && !seedConcept.isBlank()) {
            return seedModelDag(modelId);
        }

        // Phase 1 (DFS Down): expand newest unexpanded concept
        List<Integer> nextDown = repo.findUnexpandedConceptIdsForModel(modelId, 1);
        if (!nextDown.isEmpty()) {
            int conceptId = nextDown.get(0);
            aiService.expandConcept(conceptId);
            recordStep("DFS-down #" + conceptId + " for model #" + modelId);
            return true;
        }

        // Phase 2 (Expand Peak Up): expand a top concept upward
        var nextPeak = repo.findNextPeakToExpandUp(modelId);
        if (nextPeak.isPresent()) {
            int peakId = nextPeak.get();
            aiService.expandParents(peakId);
            recordStep("expanded peak #" + peakId + " upward for model #" + modelId);
            return true;
        }

        return false;
    }

    private boolean seedModelDag(int modelId) {
        String seedSlug = seedConcept.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        Integer seedId = repo.findByConceptSlug(seedSlug).stream()
                .map(c -> c.conceptId())
                .findFirst()
                .orElse(null);

        if (seedId == null) {
            var created = aiService.resolveOrCreateConcepts(seedConcept);
            recordUsageIfPaid();
            seedId = created.isEmpty() ? null : created.get(0).conceptId();
            if (paid && remainingTokenBudget.get() <= 0) {
                return false;
            }
        }
        if (seedId != null) {
            aiService.expandConcept(seedId);
            recordStep("seeded model #" + modelId + " DAG from '" + seedConcept + "' (#" + seedId + ")");
        }
        return true;
    }

    private void recordStep(String summary) {
        recordUsageIfPaid();
        int total = expanded.incrementAndGet();
        lastMessage = "[" + label + "] " + summary + " (total: " + total + ")";
        log.info("Auto-explore [{}] {} (total: {}{})",
                label, summary, total,
                paid ? ", budget left: " + remainingTokenBudget.get() : "");
    }

    private void recordUsageIfPaid() {
        if (!paid) return;
        long used = client.getLastCallTokens();
        if (used <= 0) return;
        sessionTokensUsed.addAndGet(used);
        remainingTokenBudget.updateAndGet(cur -> Math.max(0, cur - used));

        double callCostUsd = pricing.costUsd(
                client.getLastCallPromptTokens(),
                client.getLastCallCachedTokens(),
                client.getLastCallCompletionTokens());
        long totalMicros = sessionMicroDollars.addAndGet(Math.round(callCostUsd * 1_000_000.0));
        log.info("{} spend: +${} this call | session total: ${} ({} tokens)",
                label,
                String.format(Locale.ROOT, "%.5f", callCostUsd),
                String.format(Locale.ROOT, "%.5f", totalMicros / 1_000_000.0),
                sessionTokensUsed.get());
    }
}
