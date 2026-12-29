package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiClient;
import com.egg.conceptsexplorer.ai.AiClientRegistry;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Coordinates scheduled auto-exploration across all registered {@link ModelExplorer} instances.
 * - Free explorers run automatically whenever rate limits and run window allow.
 * - Paid explorers stay paused at 0 until granted a token budget via POST /api/auto-explore/budget.
 */
@Component
public class AutoExploreScheduler {

    private static final Duration USER_ACTIVITY_COOLDOWN = Duration.ofSeconds(60);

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
            String lastMessage,
            List<ModelExplorer.Status> models
    ) {}

    private final List<ModelExplorer> explorers;
    private final AiClient activityTracker;

    private final boolean enabled;
    private final String mode;
    private final LocalTime resetTimeUtc;
    private final int secondsPerCall;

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
                buildExplorers(repo, freeAiService, clientRegistry, batchSize, paidBatchSize, seedConcept),
                clientRegistry.getFreeClient(),
                enabled,
                mode,
                resetTimeUtc,
                secondsPerCall
        );
    }

    AutoExploreScheduler(
            List<ModelExplorer> explorers,
            AiClient activityTracker,
            boolean enabled,
            String mode,
            String resetTimeUtc,
            int secondsPerCall) {
        this.explorers = List.copyOf(explorers);
        this.activityTracker = activityTracker;
        this.enabled = enabled;
        this.mode = mode == null ? "jit" : mode.trim().toLowerCase(Locale.ROOT);
        this.resetTimeUtc = LocalTime.parse(resetTimeUtc);
        this.secondsPerCall = Math.max(1, secondsPerCall);
    }

    private static List<ModelExplorer> buildExplorers(
            ConceptRepository repo,
            ConceptAiService freeAiService,
            AiClientRegistry clientRegistry,
            int batchSize,
            int paidBatchSize,
            String seedConcept) {
        List<ModelExplorer> list = new ArrayList<>();
        AiClient freeClient = clientRegistry.getFreeClient();
        list.add(new ModelExplorer(
                "free", repo, freeAiService, freeClient, batchSize, false, ModelExplorer.Pricing.FREE, seedConcept));
        clientRegistry.getPaidClient().ifPresent(paidClient -> {
            ConceptAiService paidService = new ConceptAiService(repo, paidClient, new ConceptAiHelpers(repo, paidClient));
            list.add(new ModelExplorer(
                    "mistral", repo, paidService, paidClient, paidBatchSize, true, ModelExplorer.Pricing.MISTRAL_5_FLASH, seedConcept));
        });
        return list;
    }

    public AutoExploreStatus setTokenBudget(long tokens) {
        return setTokenBudget(null, tokens);
    }

    public AutoExploreStatus setTokenBudget(String label, long tokens) {
        ModelExplorer target = findPaidExplorer(label);
        if (target == null) {
            throw new IllegalStateException(label == null || label.isBlank()
                    ? "No paid model explorer is configured (e.g. set MISTRAL_AI_API_KEY)."
                    : "No paid model explorer configured for '" + label + "'.");
        }
        lastMessage = target.setTokenBudget(tokens);
        return getStatus();
    }

    public AutoExploreStatus getStatus() {
        ModelExplorer free = findFirst(false);
        ModelExplorer paid = findFirst(true);
        return new AutoExploreStatus(
                enabled,
                mode,
                free != null ? free.getClient().getModelName() : null,
                free != null && free.getClient().hasSpareQuota(),
                free != null ? free.getExpandedCount() : 0,
                paid != null ? paid.getClient().getModelName() : null,
                paid != null,
                paid != null ? paid.getRemainingTokenBudget() : 0,
                paid != null ? paid.getSessionTokensUsed() : 0,
                paid != null ? paid.getSessionCostUsd() : 0.0,
                paid != null ? paid.getExpandedCount() : 0,
                isUserRecentlyActive(),
                lastRunAt,
                lastMessage,
                explorers.stream().map(ModelExplorer::getStatus).toList()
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
        for (ModelExplorer explorer : explorers) {
            if (!explorer.isPaid() && explorer.isReadyToRun() && isInsideRunWindow(explorer)) {
                explorer.runBatch(this::isUserRecentlyActive);
                lastMessage = explorer.getLastMessage();
            }
        }
    }

    @Scheduled(fixedDelayString = "${app.auto-explore.paid-interval-ms:5000}", initialDelay = 10000)
    public void runPaidExplore() {
        if (!enabled || isUserRecentlyActive()) return;
        for (ModelExplorer explorer : explorers) {
            if (explorer.isPaid() && explorer.isReadyToRun()) {
                lastRunAt = Instant.now();
                explorer.runBatch(this::isUserRecentlyActive);
                lastMessage = explorer.getLastMessage();
            }
        }
    }

    private ModelExplorer findFirst(boolean paid) {
        return explorers.stream().filter(e -> e.isPaid() == paid).findFirst().orElse(null);
    }

    private ModelExplorer findPaidExplorer(String label) {
        if (label == null || label.isBlank()) {
            return findFirst(true);
        }
        return explorers.stream()
                .filter(e -> e.isPaid() && e.getLabel().equalsIgnoreCase(label.trim()))
                .findFirst()
                .orElse(null);
    }

    private boolean isUserRecentlyActive() {
        return activityTracker != null && activityTracker.isUserRecentlyActive(USER_ACTIVITY_COOLDOWN);
    }

    private boolean isInsideRunWindow(ModelExplorer explorer) {
        if ("immediate".equals(mode) || "always".equals(mode)) {
            return true;
        }
        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        ZonedDateTime nextReset = now.with(resetTimeUtc);
        if (!nextReset.isAfter(now)) {
            nextReset = nextReset.plusDays(1);
        }
        long secondsUntilReset = Duration.between(now, nextReset).getSeconds();

        Integer remaining = explorer.getClient().getQuotaSnapshot().remainingRequests();
        int spare = (remaining != null) ? Math.max(0, remaining) : explorer.getMaxBatchSize();
        long secondsNeeded = (long) spare * secondsPerCall;

        return secondsUntilReset <= secondsNeeded;
    }
}
