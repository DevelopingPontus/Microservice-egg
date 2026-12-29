package com.egg.conceptsexplorer.repository;

import com.egg.conceptsexplorer.model.ConceptModels.ConceptView;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

/**
 * Pure-SQL repository for data quality audits, cross-subject duplicate lookups,
 * and transactional concept merges.
 */
@Repository
public class ConceptAuditRepository {

    public record PluralPair(int singularId, String singularSlug, int pluralId, String pluralSlug, String subjectSlug) {}

    public record CrossSubjectDuplicate(String conceptSlug, long count, String locations) {}

    private final JdbcClient jdbc;

    public ConceptAuditRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<ConceptView> findCamelCaseConcepts() {
        return jdbc.sql("""
                SELECT concept_id, full_slug, concept_slug, concept_name, created_at,
                       subject_id, subject_slug, subject_name,
                       category_id, category_slug, category_name
                FROM v_concept_catalog
                WHERE REGEXP_LIKE(concept_name, '[a-z][A-Z]', 'c')
                ORDER BY concept_id ASC
                """).query(ConceptView.class).list();
    }

    public List<ConceptView> findSameCategoryAndSubject() {
        return jdbc.sql("""
                SELECT concept_id, full_slug, concept_slug, concept_name, created_at,
                       subject_id, subject_slug, subject_name,
                       category_id, category_slug, category_name
                FROM v_concept_catalog
                WHERE category_slug = subject_slug
                ORDER BY concept_id ASC
                """).query(ConceptView.class).list();
    }

    public List<PluralPair> findPluralPairs() {
        return jdbc.sql("""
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
    }

    public List<CrossSubjectDuplicate> findCrossSubjectDuplicates(int limit) {
        return jdbc.sql("""
                SELECT concept_slug,
                       COUNT(*) AS count,
                       GROUP_CONCAT(CONCAT(concept_id, ':', full_slug) ORDER BY concept_id SEPARATOR ' | ') AS locations
                FROM v_concept_catalog
                GROUP BY concept_slug
                HAVING COUNT(*) > 1
                ORDER BY count DESC, concept_slug ASC
                LIMIT :limit
                """).param("limit", limit).query(CrossSubjectDuplicate.class).list();
    }

    public List<CrossSubjectDuplicate> findCrossSubjectDuplicatesForModel(int modelId, int limit) {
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
                LIMIT :limit
                """).param("modelId", modelId).param("limit", limit).query(CrossSubjectDuplicate.class).list();
    }

    public Optional<String> findProviderForModel(int modelId) {
        return jdbc.sql("SELECT provider FROM ai_models WHERE id = :id")
                .param("id", modelId)
                .query(String.class)
                .optional();
    }

    /**
     * Safely merges dropId into keepId across all models without losing edges,
     * definitions, parameters, or aliases. Returns the dropped concept's name.
     */
    @Transactional
    public String mergeConcepts(int keepId, int dropId) {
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
        return dropName;
    }
}
