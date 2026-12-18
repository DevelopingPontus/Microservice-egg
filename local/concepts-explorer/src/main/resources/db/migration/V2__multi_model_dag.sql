-- ============================================================
-- V2: Evolve Concepts Explorer from Single-Model to Multi-Model DAG
-- Preserves all existing concepts, definitions, edges, and relation
-- purposes by attributing them to model_id = 1 (groq / openai/gpt-oss-20b).
-- ============================================================

-- 1. Create ai_models lookup table and register the current model
CREATE TABLE ai_models (
    id INT AUTO_INCREMENT PRIMARY KEY,
    provider VARCHAR(60) NOT NULL,
    model_name VARCHAR(120) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY unique_ai_models_provider_name (provider, model_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO ai_models (id, provider, model_name)
VALUES (1, 'groq', 'openai/gpt-oss-20b');

-- 2. Move existing definitions into concept_definitions (per model)
CREATE TABLE concept_definitions (
    concept_id INT NOT NULL,
    model_id INT NOT NULL,
    definition TEXT NOT NULL,
    purpose TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (concept_id, model_id),
    FULLTEXT KEY fulltext_concept_definitions_def (definition),
    CONSTRAINT fk_concept_definitions_concept
        FOREIGN KEY (concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_concept_definitions_model
        FOREIGN KEY (model_id) REFERENCES ai_models(id)
        ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO concept_definitions (concept_id, model_id, definition, purpose, created_at)
SELECT id, 1, definition, COALESCE(purpose, ''), created_at
FROM concepts
WHERE definition IS NOT NULL AND definition <> '';

-- 3. Move existing expansion statuses into concept_model_expansions (per model)
CREATE TABLE concept_model_expansions (
    concept_id INT NOT NULL,
    model_id INT NOT NULL,
    expansion_status ENUM('UNEXPANDED', 'EXPANDING', 'EXPANDED', 'LEAF')
        NOT NULL DEFAULT 'UNEXPANDED',
    parent_expansion_status ENUM('UNEXPANDED', 'EXPANDING', 'EXPANDED', 'ROOT')
        NOT NULL DEFAULT 'UNEXPANDED',
    PRIMARY KEY (concept_id, model_id),
    CONSTRAINT fk_cme_concept
        FOREIGN KEY (concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_cme_model
        FOREIGN KEY (model_id) REFERENCES ai_models(id)
        ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT INTO concept_model_expansions (concept_id, model_id, expansion_status, parent_expansion_status)
SELECT id, 1, expansion_status, parent_expansion_status
FROM concepts;

-- 4. Add model_id to concept_components and relation_purposes (preserving all rows)
ALTER TABLE relation_purposes
    DROP FOREIGN KEY fk_relation_purposes_component,
    DROP PRIMARY KEY,
    ADD COLUMN model_id INT NOT NULL DEFAULT 1 AFTER child_concept_id,
    ADD PRIMARY KEY (parent_concept_id, child_concept_id, model_id, purpose_tag_id);

ALTER TABLE concept_components
    DROP FOREIGN KEY fk_concept_components_parent,
    DROP FOREIGN KEY fk_concept_components_child,
    DROP INDEX index_concept_components_child_parent,
    DROP PRIMARY KEY,
    ADD COLUMN model_id INT NOT NULL DEFAULT 1 AFTER child_concept_id,
    ADD PRIMARY KEY (parent_concept_id, child_concept_id, model_id),
    ADD INDEX index_concept_components_child_parent_model (child_concept_id, parent_concept_id, model_id);

ALTER TABLE concept_components
    ADD CONSTRAINT fk_concept_components_parent
        FOREIGN KEY (parent_concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    ADD CONSTRAINT fk_concept_components_child
        FOREIGN KEY (child_concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE ON UPDATE RESTRICT,
    ADD CONSTRAINT fk_concept_components_model
        FOREIGN KEY (model_id) REFERENCES ai_models(id)
        ON DELETE RESTRICT ON UPDATE RESTRICT;

ALTER TABLE relation_purposes
    ADD CONSTRAINT fk_relation_purposes_component
        FOREIGN KEY (parent_concept_id, child_concept_id, model_id)
        REFERENCES concept_components(parent_concept_id, child_concept_id, model_id)
        ON DELETE CASCADE ON UPDATE RESTRICT;

-- Remove temporary DEFAULT 1 now that existing rows are migrated
ALTER TABLE concept_components ALTER COLUMN model_id DROP DEFAULT;
ALTER TABLE relation_purposes ALTER COLUMN model_id DROP DEFAULT;

-- 5. Clean up moved columns from concepts and update FULLTEXT index
ALTER TABLE concepts
    DROP INDEX fulltext_concepts_name_definition,
    DROP COLUMN definition,
    DROP COLUMN purpose,
    DROP COLUMN expansion_status,
    DROP COLUMN parent_expansion_status,
    ADD FULLTEXT KEY fulltext_concepts_name (name);

-- 6. Recreate views for the multi-model schema
CREATE OR REPLACE VIEW v_concept_catalog AS
SELECT
    c.id AS concept_id,
    CONCAT_WS('/', cat.slug, s.slug, c.slug) AS full_slug,
    c.slug AS concept_slug,
    c.name AS concept_name,
    c.created_at,
    s.id AS subject_id,
    s.slug AS subject_slug,
    s.name AS subject_name,
    cat.id AS category_id,
    cat.slug AS category_slug,
    cat.name AS category_name
FROM concepts c
JOIN subjects s ON c.subject_id = s.id
JOIN categories cat ON s.category_id = cat.id;

CREATE OR REPLACE VIEW v_concept_relations AS
SELECT
    cc.parent_concept_id,
    p.name AS parent_name,
    p.slug AS parent_slug,
    cc.child_concept_id,
    ch.name AS child_name,
    ch.slug AS child_slug,
    cc.model_id,
    m.model_name,
    pt.slug AS purpose_tag_slug,
    pt.name AS purpose_tag_name,
    rp.explanation
FROM concept_components cc
JOIN concepts p ON cc.parent_concept_id = p.id
JOIN concepts ch ON cc.child_concept_id = ch.id
JOIN ai_models m ON cc.model_id = m.id
LEFT JOIN relation_purposes rp
    ON rp.parent_concept_id = cc.parent_concept_id
   AND rp.child_concept_id = cc.child_concept_id
   AND rp.model_id = cc.model_id
LEFT JOIN purpose_tags pt ON rp.purpose_tag_id = pt.id;
