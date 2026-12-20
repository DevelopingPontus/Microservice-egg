package com.egg.conceptsexplorer.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

/**
 * Pure-SQL data quality auditor (runnable on demand or on a daily schedule)
 * and safe transactional concept-merge utility.
 */
@Service
public class ConceptAuditService {

    private static final Logger log = LoggerFactory.getLogger(ConceptAuditService.class);

    private final JdbcClient jdbc;
    private volatile AuditReport lastScheduledReport = null;

    public ConceptAuditService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record FlaggedConcept(int conceptId, String fullSlug, String conceptName) {}

    public record PluralPair(int singularId, String singularSlug, int pluralId, String pluralSlug, String subjectSlug) {}

    public record CrossSubjectDuplicate(String conceptSlug, long count, String locations) {}

    public record AuditReport(
            Instant generatedAt,
            List<FlaggedConcept> camelCaseConcepts,
            List<FlaggedConcept> sameCategoryAndSubject,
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
        List<FlaggedConcept> camelCase = jdbc.sql("""
                SELECT concept_id, full_slug, concept_name
                FROM v_concept_catalog
                WHERE REGEXP_LIKE(concept_name, '[a-z][A-Z]', 'c')
                ORDER BY concept_id ASC
                """).query(FlaggedConcept.class).list();

        List<FlaggedConcept> sameCatSub = jdbc.sql("""
                SELECT concept_id, full_slug, concept_name
                FROM v_concept_catalog
                WHERE category_slug = subject_slug
                ORDER BY concept_id ASC
                """).query(FlaggedConcept.class).list();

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
