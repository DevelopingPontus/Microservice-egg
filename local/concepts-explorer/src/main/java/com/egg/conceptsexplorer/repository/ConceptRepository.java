package com.egg.conceptsexplorer.repository;

import com.egg.conceptsexplorer.model.ConceptModels.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class ConceptRepository {

    private final JdbcClient jdbc;

    public ConceptRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ============================================================
    // AI MODELS
    // ============================================================

    public List<AiModelItem> findAllModels() {
        return jdbc.sql("SELECT id, provider, model_name FROM ai_models ORDER BY id ASC")
                .query(AiModelItem.class)
                .list();
    }

    public int findOrCreateModel(String provider, String modelName) {
        Optional<Integer> existing = jdbc.sql("""
                SELECT id FROM ai_models WHERE provider = :provider AND model_name = :modelName
                """)
                .param("provider", provider)
                .param("modelName", modelName)
                .query(Integer.class)
                .optional();
        if (existing.isPresent()) {
            return existing.get();
        }
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO ai_models (provider, model_name) VALUES (:provider, :modelName)")
                .param("provider", provider)
                .param("modelName", modelName)
                .update(keyHolder);
        return keyHolder.getKey().intValue();
    }

    // ============================================================
    // READ / SEARCH (Parameterized SQL against VIEWs)
    // ============================================================

    public Optional<ConceptView> findById(int conceptId) {
        String sql = """
                SELECT concept_id, full_slug, concept_slug, concept_name, created_at,
                       subject_id, subject_slug, subject_name,
                       category_id, category_slug, category_name
                FROM v_concept_catalog
                WHERE concept_id = :conceptId
                """;
        return jdbc.sql(sql)
                .param("conceptId", conceptId)
                .query(ConceptView.class)
                .optional();
    }

    public List<ConceptView> searchConcepts(String query, String sortBy, int limit, int offset) {
        String orderColumn = switch (sortBy == null ? "name" : sortBy) {
            case "created" -> "v.created_at DESC";
            case "subject" -> "v.subject_name ASC, v.concept_name ASC";
            default -> "v.concept_name ASC";
        };

        String pattern = "%" + (query == null ? "" : query.trim()) + "%";
        String sql = """
                SELECT v.concept_id, v.full_slug, v.concept_slug, v.concept_name, v.created_at,
                       v.subject_id, v.subject_slug, v.subject_name,
                       v.category_id, v.category_slug, v.category_name
                FROM v_concept_catalog v
                WHERE v.concept_name LIKE :pattern
                   OR v.full_slug LIKE :pattern
                   OR EXISTS (
                       SELECT 1 FROM concept_aliases ca
                       WHERE ca.concept_id = v.concept_id
                         AND ca.alias LIKE :pattern
                   )
                   OR EXISTS (
                       SELECT 1 FROM concept_definitions cd
                       WHERE cd.concept_id = v.concept_id
                         AND cd.definition LIKE :pattern
                   )
                ORDER BY %s
                LIMIT :limit OFFSET :offset
                """.formatted(orderColumn);

        return jdbc.sql(sql)
                .param("pattern", pattern)
                .param("limit", Math.clamp(limit, 1, 100))
                .param("offset", Math.max(offset, 0))
                .query(ConceptView.class)
                .list();
    }

    public List<ParentContextRow> findParentContexts(int conceptId, int modelId) {
        return jdbc.sql("""
                SELECT p.name AS parent_name,
                       GROUP_CONCAT(DISTINCT sib.name ORDER BY sib.name SEPARATOR ', ') AS other_children
                FROM concept_components cc_p
                JOIN concepts p ON p.id = cc_p.parent_concept_id
                LEFT JOIN concept_components cc_s
                       ON cc_s.parent_concept_id = p.id
                      AND cc_s.model_id = :modelId
                      AND cc_s.child_concept_id <> :conceptId
                LEFT JOIN concepts sib ON sib.id = cc_s.child_concept_id
                WHERE cc_p.child_concept_id = :conceptId
                  AND cc_p.model_id = :modelId
                GROUP BY p.id, p.name
                ORDER BY p.name
                """)
                .param("conceptId", conceptId)
                .param("modelId", modelId)
                .query(ParentContextRow.class)
                .list();
    }

    public java.util.Map<Integer, NeighborSummary> findNeighborSummaries(java.util.Collection<Integer> conceptIds, int modelId) {
        if (conceptIds == null || conceptIds.isEmpty()) return java.util.Map.of();
        return jdbc.sql("""
                SELECT c.id AS concept_id,
                       (SELECT GROUP_CONCAT(DISTINCT p.name ORDER BY p.name SEPARATOR ', ')
                        FROM concept_components cc_p
                        JOIN concepts p ON p.id = cc_p.parent_concept_id
                        WHERE cc_p.child_concept_id = c.id AND cc_p.model_id = :modelId) AS parents,
                       (SELECT GROUP_CONCAT(DISTINCT ch.name ORDER BY ch.name SEPARATOR ', ')
                        FROM concept_components cc_c
                        JOIN concepts ch ON ch.id = cc_c.child_concept_id
                        WHERE cc_c.parent_concept_id = c.id AND cc_c.model_id = :modelId) AS children
                FROM concepts c
                WHERE c.id IN (:ids)
                """)
                .param("ids", conceptIds)
                .param("modelId", modelId)
                .query(NeighborSummary.class)
                .list()
                .stream()
                .collect(java.util.stream.Collectors.toMap(NeighborSummary::conceptId, n -> n));
    }

    public List<ConceptView> findByConceptSlug(String conceptSlug) {
        if (conceptSlug == null || conceptSlug.isBlank()) return List.of();
        return jdbc.sql("""
                SELECT concept_id, full_slug, concept_slug, concept_name, created_at,
                       subject_id, subject_slug, subject_name,
                       category_id, category_slug, category_name
                FROM v_concept_catalog
                WHERE concept_slug = :slug
                ORDER BY concept_id ASC
                """)
                .param("slug", conceptSlug)
                .query(ConceptView.class)
                .list();
    }

    public List<ConceptView> findCandidatesFullText(String query, int limit) {
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) {
            return List.of();
        }
        String sql = """
                SELECT v.concept_id, v.full_slug, v.concept_slug, v.concept_name, v.created_at,
                       v.subject_id, v.subject_slug, v.subject_name,
                       v.category_id, v.category_slug, v.category_name
                FROM v_concept_catalog v
                JOIN concepts c ON c.id = v.concept_id
                WHERE MATCH(c.name) AGAINST (:query IN NATURAL LANGUAGE MODE)
                LIMIT :limit
                """;
        List<ConceptView> fullTextMatches = jdbc.sql(sql)
                .param("query", trimmed)
                .param("limit", Math.clamp(limit, 1, 50))
                .query(ConceptView.class)
                .list();

        return fullTextMatches.isEmpty() ? searchConcepts(trimmed, "name", limit, 0) : fullTextMatches;
    }

    // ============================================================
    // DEFINITIONS (Per Model)
    // ============================================================

    public Optional<ConceptDefinitionView> findDefinition(int conceptId, Integer modelId) {
        if (modelId != null) {
            return jdbc.sql("""
                    SELECT cd.concept_id, cd.model_id, m.model_name, cd.definition, cd.purpose, cd.created_at
                    FROM concept_definitions cd
                    JOIN ai_models m ON cd.model_id = m.id
                    WHERE cd.concept_id = :conceptId AND cd.model_id = :modelId
                    """)
                    .param("conceptId", conceptId)
                    .param("modelId", modelId)
                    .query(ConceptDefinitionView.class)
                    .optional();
        }
        return jdbc.sql("""
                SELECT cd.concept_id, cd.model_id, m.model_name, cd.definition, cd.purpose, cd.created_at
                FROM concept_definitions cd
                JOIN ai_models m ON cd.model_id = m.id
                WHERE cd.concept_id = :conceptId
                ORDER BY cd.created_at DESC
                LIMIT 1
                """)
                .param("conceptId", conceptId)
                .query(ConceptDefinitionView.class)
                .optional();
    }

    public int saveDefinition(int conceptId, int modelId, String definition, String purpose) {
        return jdbc.sql("""
                INSERT INTO concept_definitions (concept_id, model_id, definition, purpose)
                VALUES (:conceptId, :modelId, :definition, :purpose)
                ON DUPLICATE KEY UPDATE definition = VALUES(definition), purpose = VALUES(purpose)
                """)
                .param("conceptId", conceptId)
                .param("modelId", modelId)
                .param("definition", definition)
                .param("purpose", purpose)
                .update();
    }

    // ============================================================
    // BIDIRECTIONAL RELATIONS (Scoped by modelId or all models)
    // ============================================================

    public List<ConceptRelationView> findParentsOf(int conceptId, Integer modelId) {
        if (modelId != null) {
            return jdbc.sql("""
                    SELECT parent_concept_id, parent_name, parent_slug,
                           child_concept_id, child_name, child_slug,
                           model_id, model_name,
                           purpose_tag_slug, purpose_tag_name, explanation
                    FROM v_concept_relations
                    WHERE child_concept_id = :conceptId AND model_id = :modelId
                    ORDER BY parent_name ASC
                    """)
                    .param("conceptId", conceptId)
                    .param("modelId", modelId)
                    .query(ConceptRelationView.class)
                    .list();
        }
        return jdbc.sql("""
                SELECT parent_concept_id, parent_name, parent_slug,
                       child_concept_id, child_name, child_slug,
                       model_id, model_name,
                       purpose_tag_slug, purpose_tag_name, explanation
                FROM v_concept_relations
                WHERE child_concept_id = :conceptId
                ORDER BY parent_name ASC, model_id ASC
                """)
                .param("conceptId", conceptId)
                .query(ConceptRelationView.class)
                .list();
    }

    public List<ConceptRelationView> findChildrenOf(int conceptId, Integer modelId) {
        if (modelId != null) {
            return jdbc.sql("""
                    SELECT parent_concept_id, parent_name, parent_slug,
                           child_concept_id, child_name, child_slug,
                           model_id, model_name,
                           purpose_tag_slug, purpose_tag_name, explanation
                    FROM v_concept_relations
                    WHERE parent_concept_id = :conceptId AND model_id = :modelId
                    ORDER BY child_name ASC
                    """)
                    .param("conceptId", conceptId)
                    .param("modelId", modelId)
                    .query(ConceptRelationView.class)
                    .list();
        }
        return jdbc.sql("""
                SELECT parent_concept_id, parent_name, parent_slug,
                       child_concept_id, child_name, child_slug,
                       model_id, model_name,
                       purpose_tag_slug, purpose_tag_name, explanation
                FROM v_concept_relations
                WHERE parent_concept_id = :conceptId
                ORDER BY child_name ASC, model_id ASC
                """)
                .param("conceptId", conceptId)
                .query(ConceptRelationView.class)
                .list();
    }

    public List<ConceptParameterView> findParametersOf(int conceptId) {
        return jdbc.sql("""
                SELECT parameter_id, concept_id, concept_name,
                       parameter_type_slug, parameter_type_name, parameter_group, value, created_at
                FROM v_concept_parameters
                WHERE concept_id = :conceptId
                ORDER BY parameter_group ASC, parameter_type_name ASC
                """)
                .param("conceptId", conceptId)
                .query(ConceptParameterView.class)
                .list();
    }

    // ============================================================
    // EXPANSION STATE (Per Concept & Model)
    // ============================================================

    public ExpansionState findExpansionState(int conceptId, int modelId) {
        return jdbc.sql("""
                SELECT expansion_status, parent_expansion_status
                FROM concept_model_expansions
                WHERE concept_id = :conceptId AND model_id = :modelId
                """)
                .param("conceptId", conceptId)
                .param("modelId", modelId)
                .query(ExpansionState.class)
                .optional()
                .orElse(new ExpansionState("UNEXPANDED", "UNEXPANDED"));
    }

    private void ensureExpansionRow(int conceptId, int modelId) {
        jdbc.sql("""
                INSERT IGNORE INTO concept_model_expansions (concept_id, model_id)
                VALUES (:conceptId, :modelId)
                """)
                .param("conceptId", conceptId)
                .param("modelId", modelId)
                .update();
    }

    public boolean tryLockForExpansion(int conceptId, int modelId) {
        ensureExpansionRow(conceptId, modelId);
        int rows = jdbc.sql("""
                UPDATE concept_model_expansions
                SET expansion_status = 'EXPANDING'
                WHERE concept_id = :conceptId AND model_id = :modelId AND expansion_status = 'UNEXPANDED'
                """)
                .param("conceptId", conceptId)
                .param("modelId", modelId)
                .update();
        return rows == 1;
    }

    public int updateExpansionStatus(int conceptId, int modelId, String status) {
        ensureExpansionRow(conceptId, modelId);
        return jdbc.sql("""
                UPDATE concept_model_expansions
                SET expansion_status = :status
                WHERE concept_id = :conceptId AND model_id = :modelId
                """)
                .param("status", status)
                .param("conceptId", conceptId)
                .param("modelId", modelId)
                .update();
    }

    public boolean tryLockForParentExpansion(int conceptId, int modelId) {
        ensureExpansionRow(conceptId, modelId);
        int rows = jdbc.sql("""
                UPDATE concept_model_expansions
                SET parent_expansion_status = 'EXPANDING'
                WHERE concept_id = :conceptId AND model_id = :modelId AND parent_expansion_status = 'UNEXPANDED'
                """)
                .param("conceptId", conceptId)
                .param("modelId", modelId)
                .update();
        return rows == 1;
    }

    public int updateParentExpansionStatus(int conceptId, int modelId, String status) {
        ensureExpansionRow(conceptId, modelId);
        return jdbc.sql("""
                UPDATE concept_model_expansions
                SET parent_expansion_status = :status
                WHERE concept_id = :conceptId AND model_id = :modelId
                """)
                .param("status", status)
                .param("conceptId", conceptId)
                .param("modelId", modelId)
                .update();
    }

    public List<String> findCategorySlugsForModel(int modelId) {
        return jdbc.sql("""
                SELECT DISTINCT cat.slug
                FROM categories cat
                JOIN subjects s ON s.category_id = cat.id
                JOIN concepts c ON c.subject_id = s.id
                WHERE EXISTS (
                    SELECT 1 FROM concept_model_expansions cme
                    WHERE cme.concept_id = c.id AND cme.model_id = :modelId
                ) OR EXISTS (
                    SELECT 1 FROM concept_components cc
                    WHERE cc.model_id = :modelId
                      AND (cc.parent_concept_id = c.id OR cc.child_concept_id = c.id)
                )
                ORDER BY cat.slug
                """)
                .param("modelId", modelId)
                .query(String.class)
                .list();
    }

    public List<String> findSubjectSlugsForModel(int modelId) {
        return jdbc.sql("""
                SELECT DISTINCT s.slug
                FROM subjects s
                JOIN concepts c ON c.subject_id = s.id
                WHERE EXISTS (
                    SELECT 1 FROM concept_model_expansions cme
                    WHERE cme.concept_id = c.id AND cme.model_id = :modelId
                ) OR EXISTS (
                    SELECT 1 FROM concept_components cc
                    WHERE cc.model_id = :modelId
                      AND (cc.parent_concept_id = c.id OR cc.child_concept_id = c.id)
                )
                ORDER BY s.slug
                """)
                .param("modelId", modelId)
                .query(String.class)
                .list();
    }

    public long countExpansionsForModel(int modelId) {
        Long count = jdbc.sql("SELECT COUNT(*) FROM concept_model_expansions WHERE model_id = :modelId")
                .param("modelId", modelId)
                .query(Long.class)
                .single();
        return count != null ? count : 0L;
    }

    /**
     * Depth-first downward queue scoped strictly to this model's own DAG:
     * newest unexpanded child stubs (highest id) belonging to this model are expanded first,
     * drilling all the way down to LEAF nodes before backtracking.
     */
    public List<Integer> findUnexpandedConceptIdsForModel(int modelId, int limit) {
        return jdbc.sql("""
                SELECT c.id
                FROM concepts c
                LEFT JOIN concept_model_expansions cme
                    ON cme.concept_id = c.id AND cme.model_id = :modelId
                WHERE (cme.expansion_status IS NULL OR cme.expansion_status = 'UNEXPANDED')
                  AND (
                      cme.concept_id IS NOT NULL
                      OR EXISTS (
                          SELECT 1 FROM concept_components cc
                          WHERE cc.model_id = :modelId
                            AND (cc.parent_concept_id = c.id OR cc.child_concept_id = c.id)
                      )
                  )
                ORDER BY c.id DESC
                LIMIT :limit
                """)
                .param("modelId", modelId)
                .param("limit", Math.clamp(limit, 1, 50))
                .query(Integer.class)
                .list();
    }

    /**
     * Finds top-level concepts (fewest parents first) inside this model's own DAG
     * that have not yet been expanded upward.
     */
    public Optional<Integer> findNextPeakToExpandUp(int modelId) {
        return jdbc.sql("""
                SELECT c.id
                FROM concepts c
                LEFT JOIN concept_model_expansions cme
                    ON cme.concept_id = c.id AND cme.model_id = :modelId
                LEFT JOIN concept_components cc
                    ON cc.child_concept_id = c.id AND cc.model_id = :modelId
                WHERE (cme.parent_expansion_status IS NULL OR cme.parent_expansion_status = 'UNEXPANDED')
                  AND (
                      cme.concept_id IS NOT NULL
                      OR EXISTS (
                          SELECT 1 FROM concept_components cc2
                          WHERE cc2.model_id = :modelId
                            AND (cc2.parent_concept_id = c.id OR cc2.child_concept_id = c.id)
                      )
                  )
                GROUP BY c.id
                ORDER BY COUNT(cc.parent_concept_id) ASC, c.id ASC
                LIMIT 1
                """)
                .param("modelId", modelId)
                .query(Integer.class)
                .optional();
    }

    // ============================================================
    // LOOKUP TABLES
    // ============================================================

    public List<LookupItem> findAllCategories() {
        return jdbc.sql("SELECT id, slug, name FROM categories ORDER BY name ASC")
                .query(LookupItem.class)
                .list();
    }

    public List<SubjectItem> findAllSubjects() {
        return jdbc.sql("SELECT id, category_id, slug, name FROM subjects ORDER BY name ASC")
                .query(SubjectItem.class)
                .list();
    }

    public List<ParameterTypeItem> findAllParameterTypes() {
        return jdbc.sql("SELECT id, slug, name, parameter_group, description FROM parameter_types ORDER BY parameter_group ASC, name ASC")
                .query(ParameterTypeItem.class)
                .list();
    }

    public List<LookupItem> findAllPurposeTags() {
        return jdbc.sql("SELECT id, slug, name FROM purpose_tags ORDER BY name ASC")
                .query(LookupItem.class)
                .list();
    }

    public int findOrCreatePurposeTag(String slug, String name) {
        Optional<Integer> existing = jdbc.sql("SELECT id FROM purpose_tags WHERE slug = :slug")
                .param("slug", slug)
                .query(Integer.class)
                .optional();
        if (existing.isPresent()) return existing.get();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO purpose_tags (slug, name) VALUES (:slug, :name)")
                .param("slug", slug)
                .param("name", name)
                .update(keyHolder);
        return keyHolder.getKey().intValue();
    }

    public Optional<ParameterTypeItem> findParameterTypeBySlug(String slug) {
        return jdbc.sql("SELECT id, slug, name, parameter_group, description FROM parameter_types WHERE slug = :slug")
                .param("slug", slug)
                .query(ParameterTypeItem.class)
                .optional();
    }

    public int findOrCreateParameterType(String slug, String name, String parameterGroup, String description) {
        Optional<Integer> existing = jdbc.sql("SELECT id FROM parameter_types WHERE slug = :slug")
                .param("slug", slug)
                .query(Integer.class)
                .optional();
        if (existing.isPresent()) return existing.get();
        String group = ("LEARN".equals(parameterGroup) || "APPLY".equals(parameterGroup) || "METRIC".equals(parameterGroup))
                ? parameterGroup : "APPLY";
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO parameter_types (slug, name, parameter_group, description) VALUES (:slug, :name, :parameterGroup, :description)")
                .param("slug", slug)
                .param("name", name)
                .param("parameterGroup", group)
                .param("description", description)
                .update(keyHolder);
        return keyHolder.getKey().intValue();
    }

    public int findOrCreateCategory(String slug, String name) {
        Optional<Integer> existing = jdbc.sql("SELECT id FROM categories WHERE slug = :slug")
                .param("slug", slug)
                .query(Integer.class)
                .optional();
        if (existing.isPresent()) return existing.get();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO categories (slug, name) VALUES (:slug, :name)")
                .param("slug", slug)
                .param("name", name)
                .update(keyHolder);
        return keyHolder.getKey().intValue();
    }

    public int findOrCreateSubject(int categoryId, String slug, String name) {
        Optional<Integer> existing = jdbc.sql("SELECT id FROM subjects WHERE category_id = :categoryId AND slug = :slug")
                .param("categoryId", categoryId)
                .param("slug", slug)
                .query(Integer.class)
                .optional();
        if (existing.isPresent()) return existing.get();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO subjects (category_id, slug, name) VALUES (:categoryId, :slug, :name)")
                .param("categoryId", categoryId)
                .param("slug", slug)
                .param("name", name)
                .update(keyHolder);
        return keyHolder.getKey().intValue();
    }

    // ============================================================
    // CRUD & DAG WRITE HELPERS
    // ============================================================

    public int createConceptStub(int subjectId, String slug, String name) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO concepts (subject_id, slug, name) VALUES (:subjectId, :slug, :name)")
                .param("subjectId", subjectId)
                .param("slug", slug)
                .param("name", name)
                .update(keyHolder);
        return keyHolder.getKey().intValue();
    }

    public int findOrCreateConceptStub(int subjectId, String slug, String name) {
        Optional<Integer> existing = jdbc.sql("SELECT id FROM concepts WHERE subject_id = :subjectId AND slug = :slug")
                .param("subjectId", subjectId)
                .param("slug", slug)
                .query(Integer.class)
                .optional();
        return existing.orElseGet(() -> createConceptStub(subjectId, slug, name));
    }

    public int linkComponent(int parentConceptId, int childConceptId, int modelId) {
        return jdbc.sql("""
                INSERT IGNORE INTO concept_components (parent_concept_id, child_concept_id, model_id)
                VALUES (:parentId, :childId, :modelId)
                """)
                .param("parentId", parentConceptId)
                .param("childId", childConceptId)
                .param("modelId", modelId)
                .update();
    }

    public int addRelationPurpose(int parentConceptId, int childConceptId, int modelId, int purposeTagId, String explanation) {
        return jdbc.sql("""
                INSERT INTO relation_purposes (parent_concept_id, child_concept_id, model_id, purpose_tag_id, explanation)
                VALUES (:parentId, :childId, :modelId, :tagId, :explanation)
                ON DUPLICATE KEY UPDATE explanation = VALUES(explanation)
                """)
                .param("parentId", parentConceptId)
                .param("childId", childConceptId)
                .param("modelId", modelId)
                .param("tagId", purposeTagId)
                .param("explanation", explanation)
                .update();
    }

    public int addConceptParameter(int conceptId, int parameterTypeId, String value) {
        return jdbc.sql("""
                INSERT INTO concept_parameters (concept_id, parameter_type_id, value)
                VALUES (:conceptId, :parameterTypeId, :value)
                """)
                .param("conceptId", conceptId)
                .param("parameterTypeId", parameterTypeId)
                .param("value", value)
                .update();
    }

    public boolean tryMoveConceptToSubject(int conceptId, int newSubjectId) {
        Integer collision = jdbc.sql("""
                SELECT COUNT(*)
                FROM concepts c1
                JOIN concepts c2
                  ON c2.subject_id = :newSubjectId
                 AND c2.slug = c1.slug
                 AND c2.id <> c1.id
                WHERE c1.id = :conceptId
                """)
                .param("conceptId", conceptId)
                .param("newSubjectId", newSubjectId)
                .query(Integer.class)
                .single();
        if (collision != null && collision > 0) {
            return false;
        }
        return jdbc.sql("UPDATE concepts SET subject_id = :newSubjectId WHERE id = :conceptId AND subject_id <> :newSubjectId")
                .param("conceptId", conceptId)
                .param("newSubjectId", newSubjectId)
                .update() > 0;
    }

    public int addConceptAlias(int conceptId, String alias) {
        return jdbc.sql("""
                INSERT IGNORE INTO concept_aliases (concept_id, alias)
                VALUES (:conceptId, :alias)
                """)
                .param("conceptId", conceptId)
                .param("alias", alias)
                .update();
    }

    public int deleteConcept(int conceptId) {
        return jdbc.sql("DELETE FROM concepts WHERE id = :conceptId")
                .param("conceptId", conceptId)
                .update();
    }

    // ============================================================
    // REPORTS (GROUP BY + Aggregates)
    // ============================================================

    public List<SubjectCountReport> reportCountsBySubject() {
        return jdbc.sql("""
                SELECT cat.name AS category_name, s.name AS subject_name, COUNT(c.id) AS concept_count
                FROM categories cat
                JOIN subjects s ON s.category_id = cat.id
                LEFT JOIN concepts c ON c.subject_id = s.id
                GROUP BY cat.id, cat.name, s.id, s.name
                ORDER BY concept_count DESC, category_name ASC
                """).query(SubjectCountReport.class).list();
    }

    public List<ReusedConceptReport> reportMostReusedConcepts() {
        return jdbc.sql("""
                SELECT c.id AS concept_id, c.name AS concept_name, COUNT(DISTINCT cc.parent_concept_id) AS parent_count
                FROM concepts c
                JOIN concept_components cc ON cc.child_concept_id = c.id
                GROUP BY c.id, c.name
                ORDER BY parent_count DESC, c.name ASC
                """).query(ReusedConceptReport.class).list();
    }

    // ============================================================
    // FULL GRAPH EXPORT (For 3D Force-Directed Graph View)
    // ============================================================

    public List<GraphNode> findAllGraphNodes(Integer modelId) {
        if (modelId != null) {
            return jdbc.sql("""
                    SELECT v.concept_id AS id, v.concept_name AS name, v.full_slug, v.subject_name, v.category_name,
                           COALESCE(cme.expansion_status, 'UNEXPANDED') AS expansion_status,
                           COALESCE(cme.parent_expansion_status, 'UNEXPANDED') AS parent_expansion_status
                    FROM v_concept_catalog v
                    LEFT JOIN concept_model_expansions cme
                        ON cme.concept_id = v.concept_id AND cme.model_id = :modelId
                    ORDER BY v.concept_id ASC
                    """)
                    .param("modelId", modelId)
                    .query(GraphNode.class)
                    .list();
        }
        return jdbc.sql("""
                SELECT concept_id AS id, concept_name AS name, full_slug, subject_name, category_name,
                       'UNEXPANDED' AS expansion_status, 'UNEXPANDED' AS parent_expansion_status
                FROM v_concept_catalog
                ORDER BY concept_id ASC
                """).query(GraphNode.class).list();
    }

    public List<GraphEdge> findAllGraphEdges(Integer modelId) {
        if (modelId != null) {
            return jdbc.sql("""
                    SELECT parent_concept_id AS source, child_concept_id AS target, model_id
                    FROM concept_components
                    WHERE model_id = :modelId
                    """)
                    .param("modelId", modelId)
                    .query(GraphEdge.class)
                    .list();
        }
        return jdbc.sql("""
                SELECT parent_concept_id AS source, child_concept_id AS target, model_id
                FROM concept_components
                """).query(GraphEdge.class).list();
    }
}
