package com.egg.conceptsexplorer.service;

import com.egg.conceptsexplorer.ai.AiClient;
import com.egg.conceptsexplorer.ai.AiClientRegistry;
import com.egg.conceptsexplorer.ai.AiDtos.DuplicateDecision;
import com.egg.conceptsexplorer.ai.PromptTemplates;
import com.egg.conceptsexplorer.model.ConceptModels.ConceptRelationView;
import com.egg.conceptsexplorer.model.ConceptModels.ConceptView;
import com.egg.conceptsexplorer.repository.ConceptRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Collectors;

/**
 * Pure-SQL data quality auditor (runnable on demand or on a daily schedule)
 * and safe transactional concept-merge utility.
 */
@Service
public class ConceptAuditService {

    private static final Logger log = LoggerFactory.getLogger(ConceptAuditService.class);

    private final JdbcClient jdbc;
    private final ConceptRepository repo;
    private final AiClientRegistry clientRegistry;
    private final ConceptAiHelpers helpers;
    private volatile AuditReport lastScheduledReport = null;
    private final Queue<QueuedHealTask> healQueue = new ConcurrentLinkedQueue<>();

    public ConceptAuditService(
            JdbcClient jdbc,
            ConceptRepository repo,
            AiClientRegistry clientRegistry,
            ConceptAiHelpers helpers) {
        this.jdbc = jdbc;
        this.repo = repo;
        this.clientRegistry = clientRegistry;
        this.helpers = helpers;
    }

    public record QueuedHealTask(String conceptSlug, Integer modelId, String provider, boolean dryRun) {}

    public record HealResponse(
            String provider,
            int processedCount,
            int queuedCount,
            List<HealAction> actions
    ) {}

    public int getHealQueueSize() {
        return healQueue.size();
    }

    public record HealAction(
            String conceptSlug,
            boolean shouldMerge,
            Integer keepId,
            List<Integer> dropIds,
            String targetRealm,
            boolean applied,
            String reason
    ) {}

    public record PluralPair(int singularId, String singularSlug, int pluralId, String pluralSlug, String subjectSlug) {}

    public record CrossSubjectDuplicate(String conceptSlug, long count, String locations) {}

    public record AuditReport(
            Instant generatedAt,
            List<ConceptView> camelCaseConcepts,
            List<ConceptView> sameCategoryAndSubject,
            List<PluralPair> pluralPairs,
            List<CrossSubjectDuplicate> crossSubjectDuplicates
    ) {}

    public AuditReport getLastScheduledReport() {
        return lastScheduledReport;
    }

    @Scheduled(cron = "${app.audit.cron:0 0 6 * * *}")
    public void runScheduledAudit() {
        AuditReport report = runAudit();
        this.lastScheduledReport = report;
        log.info("Scheduled DB Audit: {} CamelCase, {} category==subject, {} plural pairs, {} cross-subject slugs",
                report.camelCaseConcepts().size(),
                report.sameCategoryAndSubject().size(),
                report.pluralPairs().size(),
                report.crossSubjectDuplicates().size());
    }

    public AuditReport runAudit() {
        List<ConceptView> camelCase = jdbc.sql("""
                SELECT concept_id, full_slug, concept_slug, concept_name, created_at,
                       subject_id, subject_slug, subject_name,
                       category_id, category_slug, category_name
                FROM v_concept_catalog
                WHERE REGEXP_LIKE(concept_name, '[a-z][A-Z]', 'c')
                ORDER BY concept_id ASC
                """).query(ConceptView.class).list();

        List<ConceptView> sameCatSub = jdbc.sql("""
                SELECT concept_id, full_slug, concept_slug, concept_name, created_at,
                       subject_id, subject_slug, subject_name,
                       category_id, category_slug, category_name
                FROM v_concept_catalog
                WHERE category_slug = subject_slug
                ORDER BY concept_id ASC
                """).query(ConceptView.class).list();

        List<PluralPair> pluralPairs = jdbc.sql("""
                SELECT c1.id AS singular_id, c1.slug AS singular_slug,
                       c2.id AS plural_id, c2.slug AS plural_slug,
                       s.slug AS subject_slug
                FROM concepts c1
                JOIN concepts c2
                    ON c2.subject_id = c1.subject_id
                   AND c2.slug = CONCAT(c1.slug, 's')
                JOIN subjects s ON s.id = c1.subject_id
                ORDER BY s.slug ASC, c1.slug ASC
                """).query(PluralPair.class).list();

        List<CrossSubjectDuplicate> crossSubject = jdbc.sql("""
                SELECT concept_slug,
                       COUNT(*) AS count,
                       GROUP_CONCAT(CONCAT(concept_id, ':', full_slug) ORDER BY concept_id SEPARATOR ' | ') AS locations
                FROM v_concept_catalog
                GROUP BY concept_slug
                HAVING COUNT(*) > 1
                ORDER BY count DESC, concept_slug ASC
                LIMIT 50
                """).query(CrossSubjectDuplicate.class).list();

        return new AuditReport(Instant.now(), camelCase, sameCatSub, pluralPairs, crossSubject);
    }

    /**
     * Evaluates cross-subject duplicate groups using the exact model/provider that generated the DAG.
     * If the provider's rate limit is reached (e.g. Groq free tier), remaining slugs are queued
     * and automatically drained by {@link #drainHealQueue()} once quota refreshes.
     */
    public HealResponse healCrossSubjectDuplicates(Integer modelId, boolean dryRun) {
        String provider = resolveProviderForModel(modelId);
        AiClient client = clientRegistry.getClientForProvider(provider);
        clientRegistry.getFreeClient().markInteractiveActivity();

        List<CrossSubjectDuplicate> groups = findCrossSubjectDuplicatesForModel(modelId);
        List<HealAction> actions = new ArrayList<>();
        int queued = 0;

        for (int i = 0; i < groups.size(); i++) {
            CrossSubjectDuplicate group = groups.get(i);
            if (!client.hasSpareQuota()) {
                enqueueRemaining(groups, i, modelId, provider, dryRun);
                queued = groups.size() - i;
                break;
            }
            try {
                HealAction action = adjudicateAndHealGroup(group.conceptSlug(), modelId, client, dryRun);
                if (action != null) {
                    actions.add(action);
                }
            } catch (RuntimeException e) {
                log.warn("Audit heal paused on slug '{}' (provider={}): {} — queueing remaining {} groups",
                        group.conceptSlug(), provider, e.getMessage(), groups.size() - i);
                enqueueRemaining(groups, i, modelId, provider, dryRun);
                queued = groups.size() - i;
                break;
            }
        }
        return new HealResponse(provider, actions.size(), queued, actions);
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    public void drainHealQueue() {
        if (healQueue.isEmpty()) return;
        if (clientRegistry.getFreeClient().isUserRecentlyActive(Duration.ofSeconds(60))) return;

        int processed = 0;
        int maxPerTick = 3;
        while (processed < maxPerTick && !healQueue.isEmpty()) {
            QueuedHealTask task = healQueue.peek();
            if (task == null) break;
            AiClient client = clientRegistry.getClientForProvider(task.provider());
            if (!client.hasSpareQuota()) {
                log.debug("Heal queue waiting for {} quota ({} tasks remaining)", task.provider(), healQueue.size());
                break;
            }
            healQueue.poll();
            try {
                adjudicateAndHealGroup(task.conceptSlug(), task.modelId(), client, task.dryRun());
                processed++;
            } catch (RuntimeException e) {
                log.warn("Queued heal failed for '{}': {} — re-queueing", task.conceptSlug(), e.getMessage());
                healQueue.offer(task);
                break;
            }
        }
    }

    private void enqueueRemaining(List<CrossSubjectDuplicate> groups, int startIndex, Integer modelId, String provider, boolean dryRun) {
        for (int j = startIndex; j < groups.size(); j++) {
            String slug = groups.get(j).conceptSlug();
            boolean alreadyQueued = healQueue.stream()
                    .anyMatch(t -> t.conceptSlug().equals(slug) && t.provider().equals(provider));
            if (!alreadyQueued) {
                healQueue.offer(new QueuedHealTask(slug, modelId, provider, dryRun));
            }
        }
        log.info("Queued {} duplicate slug(s) for provider '{}' (total queue size: {})",
                groups.size() - startIndex, provider, healQueue.size());
    }

    private String resolveProviderForModel(Integer modelId) {
        if (modelId == null) {
            return clientRegistry.getFreeClient().getProvider();
        }
        return jdbc.sql("SELECT provider FROM ai_models WHERE id = :id")
                .param("id", modelId)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Model not found: " + modelId));
    }

    private List<CrossSubjectDuplicate> findCrossSubjectDuplicatesForModel(Integer modelId) {
        if (modelId == null) {
            return runAudit().crossSubjectDuplicates();
        }
        return jdbc.sql("""
                SELECT v.concept_slug,
                       COUNT(*) AS count,
                       GROUP_CONCAT(CONCAT(v.concept_id, ':', v.full_slug) ORDER BY v.concept_id SEPARATOR ' | ') AS locations
                FROM v_concept_catalog v
                WHERE EXISTS (
                    SELECT 1 FROM concept_components cc
                    WHERE cc.model_id = :modelId
                      AND (cc.parent_concept_id = v.concept_id OR cc.child_concept_id = v.concept_id)
                )
                GROUP BY v.concept_slug
                HAVING COUNT(*) > 1
                ORDER BY count DESC, v.concept_slug ASC
                LIMIT 50
                """)
                .param("modelId", modelId)
                .query(CrossSubjectDuplicate.class)
                .list();
    }

    private HealAction adjudicateAndHealGroup(String slug, Integer modelId, AiClient client, boolean dryRun) {
        List<ConceptView> members = jdbc.sql("""
                SELECT concept_id, full_slug, concept_slug, concept_name, created_at,
                       subject_id, subject_slug, subject_name,
                       category_id, category_slug, category_name
                FROM v_concept_catalog
                WHERE concept_slug = :slug
                ORDER BY concept_id ASC
                """)
                .param("slug", slug)
                .query(ConceptView.class)
                .list();
        if (members.size() < 2) return null;

        StringBuilder prompt = new StringBuilder("Duplicate slug group: ")
                .append(slug).append("\n");
        for (ConceptView m : members) {
            String parentsCsv = repo.findParentsOf(m.conceptId(), modelId).stream()
                    .map(ConceptRelationView::parentName)
                    .distinct()
                    .limit(8)
                    .collect(Collectors.joining(", "));
            String childrenCsv = repo.findChildrenOf(m.conceptId(), modelId).stream()
                    .map(ConceptRelationView::childName)
                    .distinct()
                    .limit(8)
                    .collect(Collectors.joining(", "));
            prompt.append("- id=").append(m.conceptId())
                    .append(": ").append(m.conceptName())
                    .append(" (").append(m.categoryName()).append(" / ").append(m.subjectName()).append(")\n")
                    .append("  parents: ").append(parentsCsv.isEmpty() ? "(none)" : parentsCsv).append("\n")
                    .append("  children: ").append(childrenCsv.isEmpty() ? "(none)" : childrenCsv).append("\n");
        }

        DuplicateDecision decision = client.callStructured(
                PromptTemplates.adjudicateDuplicate(prompt.toString()),
                "adjudicate_duplicate",
                DuplicateDecision.class);

        boolean applied = false;
        if (decision != null && decision.shouldMerge()
                && decision.keepId() != null && decision.dropIds() != null) {
            List<Integer> validIds = members.stream().map(ConceptView::conceptId).toList();
            if (validIds.contains(decision.keepId())) {
                List<Integer> validDrops = decision.dropIds().stream()
                        .filter(id -> id != null && !id.equals(decision.keepId()) && validIds.contains(id))
                        .distinct()
                        .toList();
                String targetRealm = (decision.targetCategory() != null && !decision.targetCategory().isBlank()
                        && decision.targetSubject() != null && !decision.targetSubject().isBlank())
                        ? decision.targetCategory().trim() + " / " + decision.targetSubject().trim()
                        : null;
                if (!dryRun) {
                    for (int dropId : validDrops) {
                        mergeConcepts(decision.keepId(), dropId);
                    }
                    if (targetRealm != null) {
                        String catSlug = helpers.truncate(helpers.toSlug(decision.targetCategory()), 120);
                        String subSlug = helpers.truncate(helpers.toSlug(decision.targetSubject()), 120);
                        if (!catSlug.isEmpty() && !subSlug.isEmpty()) {
                            int catId = repo.findOrCreateCategory(catSlug, helpers.truncate(decision.targetCategory().trim(), 120));
                            int subId = repo.findOrCreateSubject(catId, subSlug, helpers.truncate(decision.targetSubject().trim(), 120));
                            repo.tryMoveConceptToSubject(decision.keepId(), subId);
                        }
                    }
                    applied = !validDrops.isEmpty() || targetRealm != null;
                }
                log.info("Audit heal ({}, provider={}) slug='{}': MERGE {} -> #{} (targetRealm={}) | {}",
                        dryRun ? "dryRun" : "applied", client.getProvider(), slug, validDrops, decision.keepId(), targetRealm, decision.reason());
                return new HealAction(slug, true, decision.keepId(), validDrops, targetRealm, applied, decision.reason());
            }
        }
        String reason = decision != null ? decision.reason() : "No decision";
        log.info("Audit heal ({}, provider={}) slug='{}': KEEP_SEPARATE | {}",
                dryRun ? "dryRun" : "applied", client.getProvider(), slug, reason);
        return new HealAction(slug, false, null, List.of(), null, false, reason);
    }

    /**
     * Safely merges dropId into keepId across all models without losing edges,
     * definitions, parameters, or aliases.
     */
    @Transactional
    public void mergeConcepts(int keepId, int dropId) {
        if (keepId == dropId) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "keepId and dropId must differ");
        }
        String dropName = jdbc.sql("SELECT name FROM concepts WHERE id = :id")
                .param("id", dropId)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "dropId not found"));

        boolean keepExists = jdbc.sql("SELECT COUNT(*) FROM concepts WHERE id = :id")
                .param("id", keepId)
                .query(Integer.class)
                .single() > 0;
        if (!keepExists) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "keepId not found");
        }

        // 1. Copy outgoing & incoming edges to keepId (skip self-loops)
        jdbc.sql("""
                INSERT IGNORE INTO concept_components (parent_concept_id, child_concept_id, model_id)
                SELECT :keepId, child_concept_id, model_id
                FROM concept_components
                WHERE parent_concept_id = :dropId AND child_concept_id <> :keepId
                """).param("keepId", keepId).param("dropId", dropId).update();

        jdbc.sql("""
                INSERT IGNORE INTO concept_components (parent_concept_id, child_concept_id, model_id)
                SELECT parent_concept_id, :keepId, model_id
                FROM concept_components
                WHERE child_concept_id = :dropId AND parent_concept_id <> :keepId
                """).param("keepId", keepId).param("dropId", dropId).update();

        // 2. Copy definitions, parameters, and aliases
        jdbc.sql("""
                INSERT IGNORE INTO concept_definitions (concept_id, model_id, definition, purpose, created_at)
                SELECT :keepId, model_id, definition, purpose, created_at
                FROM concept_definitions WHERE concept_id = :dropId
                """).param("keepId", keepId).param("dropId", dropId).update();

        jdbc.sql("""
                UPDATE concept_parameters SET concept_id = :keepId WHERE concept_id = :dropId
                """).param("keepId", keepId).param("dropId", dropId).update();

        jdbc.sql("""
                INSERT IGNORE INTO concept_aliases (concept_id, alias)
                SELECT :keepId, alias FROM concept_aliases WHERE concept_id = :dropId
                """).param("keepId", keepId).param("dropId", dropId).update();

        jdbc.sql("""
                INSERT IGNORE INTO concept_aliases (concept_id, alias) VALUES (:keepId, :alias)
                """).param("keepId", keepId).param("alias", dropName).update();

        // 3. Delete merged concept (cascades remaining old edges/expansions)
        jdbc.sql("DELETE FROM concepts WHERE id = :dropId").param("dropId", dropId).update();
        log.info("Merged concept #{} ('{}') into concept #{}", dropId, dropName, keepId);
    }
}
