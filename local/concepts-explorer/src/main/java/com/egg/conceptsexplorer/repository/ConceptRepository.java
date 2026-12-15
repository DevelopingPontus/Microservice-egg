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
    // READ / SEARCH (Parameterized SQL against VIEWs)
    // ============================================================

    public Optional<ConceptView> findById(int conceptId) {
        String sql = """
                SELECT concept_id, full_slug, concept_slug, concept_name, definition, purpose,
                       expansion_status, parent_expansion_status, created_at, subject_id, subject_slug, subject_name,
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
        // Strict allowlist for ORDER BY (SQL cannot parameterize column names)
        String orderColumn = switch (sortBy == null ? "name" : sortBy) {
            case "created" -> "created_at DESC";
            case "subject" -> "subject_name ASC, concept_name ASC";
            default -> "concept_name ASC";
        };

        String pattern = "%" + (query == null ? "" : query.trim()) + "%";
        String sql = """
                SELECT v.concept_id, v.full_slug, v.concept_slug, v.concept_name, v.definition, v.purpose,
                       v.expansion_status, v.parent_expansion_status, v.created_at, v.subject_id, v.subject_slug, v.subject_name,
                       v.category_id, v.category_slug, v.category_name
                FROM v_concept_catalog v
                WHERE v.concept_name LIKE :pattern
                   OR v.full_slug LIKE :pattern
                   OR v.definition LIKE :pattern
                   OR EXISTS (
                       SELECT 1 FROM concept_aliases ca
                       WHERE ca.concept_id = v.concept_id
                         AND ca.alias LIKE :pattern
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

    /**
     * Multi-word candidate lookup using MySQL FULLTEXT index, falling back to LIKE + aliases
     * for short terms (e.g., 2-letter abbreviations like "db").
     */
    public List<ConceptView> findCandidatesFullText(String query, int limit) {
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) {
            return List.of();
        }
        String sql = """
                SELECT v.concept_id, v.full_slug, v.concept_slug, v.concept_name, v.definition, v.purpose,
                       v.expansion_status, v.parent_expansion_status, v.created_at, v.subject_id, v.subject_slug, v.subject_name,
                       v.category_id, v.category_slug, v.category_name
                FROM v_concept_catalog v
                JOIN concepts c ON c.id = v.concept_id
                WHERE MATCH(c.name, c.definition) AGAINST (:query IN NATURAL LANGUAGE MODE)
                LIMIT :limit
                """;
        List<ConceptView> fullTextMatches = jdbc.sql(sql)
                .param("query", trimmed)
                .param("limit", Math.clamp(limit, 1, 50))
                .query(ConceptView.class)
                .list();

        return fullTextMatches.isEmpty() ? searchConcepts(trimmed, "name", limit, 0) : fullTextMatches;
    }

    /** Above the center node: concepts that this concept is a component of. */
    public List<ConceptRelationView> findParentsOf(int conceptId) {
        String sql = """
                SELECT parent_concept_id, parent_name, parent_slug,
                       child_concept_id, child_name, child_slug,
                       purpose_tag_slug, purpose_tag_name, explanation
                FROM v_concept_relations
                WHERE child_concept_id = :conceptId
                ORDER BY parent_name ASC
                """;
        return jdbc.sql(sql)
                .param("conceptId", conceptId)
                .query(ConceptRelationView.class)
                .list();
    }

    /** Below the center node: child concepts that make up this concept. */
    public List<ConceptRelationView> findChildrenOf(int conceptId) {
        String sql = """
                SELECT parent_concept_id, parent_name, parent_slug,
                       child_concept_id, child_name, child_slug,
                       purpose_tag_slug, purpose_tag_name, explanation
                FROM v_concept_relations
                WHERE parent_concept_id = :conceptId
                ORDER BY child_name ASC
                """;
        return jdbc.sql(sql)
                .param("conceptId", conceptId)
                .query(ConceptRelationView.class)
                .list();
    }

    public List<ConceptParameterView> findParametersOf(int conceptId) {
        String sql = """
                SELECT parameter_id, concept_id, concept_name,
                       parameter_type_slug, parameter_type_name, parameter_group, value, created_at
                FROM v_concept_parameters
                WHERE concept_id = :conceptId
                ORDER BY parameter_group ASC, parameter_type_name ASC
                """;
        return jdbc.sql(sql)
                .param("conceptId", conceptId)
                .query(ConceptParameterView.class)
                .list();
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
        if (existing.isPresent()) {
            return existing.get();
        }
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
        if (existing.isPresent()) {
            return existing.get();
        }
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
        if (existing.isPresent()) {
            return existing.get();
        }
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
        if (existing.isPresent()) {
            return existing.get();
        }
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO subjects (category_id, slug, name) VALUES (:categoryId, :slug, :name)")
                .param("categoryId", categoryId)
                .param("slug", slug)
                .param("name", name)
                .update(keyHolder);
        return keyHolder.getKey().intValue();
    }

    // ============================================================
    // CRUD & DAG WRITE HELPERS (Parameterized SQL)
    // ============================================================

    public int createConceptStub(int subjectId, String slug, String name) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO concepts (subject_id, slug, name, expansion_status)
                VALUES (:subjectId, :slug, :name, 'UNEXPANDED')
                """)
                .param("subjectId", subjectId)
                .param("slug", slug)
                .param("name", name)
                .update(keyHolder);
        return keyHolder.getKey().intValue();
    }

    public int findOrCreateConceptStub(int subjectId, String slug, String name) {
        Optional<Integer> existing = jdbc.sql("""
                SELECT id FROM concepts WHERE subject_id = :subjectId AND slug = :slug
                """)
                .param("subjectId", subjectId)
                .param("slug", slug)
                .query(Integer.class)
                .optional();

        return existing.orElseGet(() -> createConceptStub(subjectId, slug, name));
    }

    public int updateDefinition(int conceptId, String definition, String purpose) {
        return jdbc.sql("""
                UPDATE concepts
                SET definition = :definition,
                    purpose = :purpose
                WHERE id = :conceptId
                """)
                .param("definition", definition)
                .param("purpose", purpose)
                .param("conceptId", conceptId)
                .update();
    }

    public boolean tryLockForExpansion(int conceptId) {
        int rows = jdbc.sql("""
                UPDATE concepts
                SET expansion_status = 'EXPANDING'
                WHERE id = :conceptId AND expansion_status = 'UNEXPANDED'
                """)
                .param("conceptId", conceptId)
                .update();
        return rows == 1;
    }

    public int updateExpansionStatus(int conceptId, String status) {
        return jdbc.sql("""
                UPDATE concepts
                SET expansion_status = :status
                WHERE id = :conceptId
                """)
                .param("status", status)
                .param("conceptId", conceptId)
                .update();
    }

    public boolean tryLockForParentExpansion(int conceptId) {
        int rows = jdbc.sql("""
                UPDATE concepts
                SET parent_expansion_status = 'EXPANDING'
                WHERE id = :conceptId AND parent_expansion_status = 'UNEXPANDED'
                """)
                .param("conceptId", conceptId)
                .update();
        return rows == 1;
    }

    public int updateParentExpansionStatus(int conceptId, String status) {
        return jdbc.sql("""
                UPDATE concepts
                SET parent_expansion_status = :status
                WHERE id = :conceptId
                """)
                .param("status", status)
                .param("conceptId", conceptId)
                .update();
    }

    public int linkComponent(int parentConceptId, int childConceptId) {
        return jdbc.sql("""
                INSERT IGNORE INTO concept_components (parent_concept_id, child_concept_id)
                VALUES (:parentId, :childId)
                """)
                .param("parentId", parentConceptId)
                .param("childId", childConceptId)
                .update();
    }

    public int addRelationPurpose(int parentConceptId, int childConceptId, int purposeTagId, String explanation) {
        return jdbc.sql("""
                INSERT INTO relation_purposes (parent_concept_id, child_concept_id, purpose_tag_id, explanation)
                VALUES (:parentId, :childId, :tagId, :explanation)
                ON DUPLICATE KEY UPDATE explanation = VALUES(explanation)
                """)
                .param("parentId", parentConceptId)
                .param("childId", childConceptId)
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
        String sql = """
                SELECT cat.name AS category_name, s.name AS subject_name, COUNT(c.id) AS concept_count
                FROM categories cat
                JOIN subjects s ON s.category_id = cat.id
                LEFT JOIN concepts c ON c.subject_id = s.id
                GROUP BY cat.id, cat.name, s.id, s.name
                ORDER BY concept_count DESC, category_name ASC
                """;
        return jdbc.sql(sql).query(SubjectCountReport.class).list();
    }

    public List<ReusedConceptReport> reportMostReusedConcepts() {
        String sql = """
                SELECT c.id AS concept_id, c.name AS concept_name, COUNT(cc.parent_concept_id) AS parent_count
                FROM concepts c
                JOIN concept_components cc ON cc.child_concept_id = c.id
                GROUP BY c.id, c.name
                ORDER BY parent_count DESC, c.name ASC
                """;
        return jdbc.sql(sql).query(ReusedConceptReport.class).list();
    }
}
