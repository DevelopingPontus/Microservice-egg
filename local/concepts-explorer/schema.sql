-- ============================================================
-- Concepts Explorer — MySQL 8+ Multi-Model Schema (Explicit Defaults)
-- Engine: InnoDB (ACID transactions, clustered PK, FK support)
-- Charset/Collation: utf8mb4 / utf8mb4_unicode_ci (case-insensitive)
-- ============================================================

CREATE DATABASE IF NOT EXISTS concepts_explorer
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE concepts_explorer;

-- ============================================================
-- PUBLIC LAYER: Shared, Context-Free Knowledge Graph
-- ============================================================

-- 1. AI Models (Tracks which LLM model generated each DAG edge or definition)
CREATE TABLE ai_models (
    id INT AUTO_INCREMENT PRIMARY KEY,
    provider VARCHAR(60) NOT NULL,
    model_name VARCHAR(120) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY unique_ai_models_provider_name (provider, model_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2. Categories (Top-level domains, e.g., Computer Science, Biology)
CREATE TABLE categories (
    id INT AUTO_INCREMENT PRIMARY KEY,
    slug VARCHAR(120) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    CONSTRAINT check_categories_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 3. Subjects (Sub-domains, e.g., Databases, Networking)
CREATE TABLE subjects (
    id INT AUTO_INCREMENT PRIMARY KEY,
    category_id INT NOT NULL,
    slug VARCHAR(120) NOT NULL,
    name VARCHAR(120) NOT NULL,
    UNIQUE KEY unique_subjects_category_slug (category_id, slug),
    CONSTRAINT check_subjects_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c')),
    CONSTRAINT fk_subjects_category
        FOREIGN KEY (category_id) REFERENCES categories(id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 4. Concepts (Canonical, model-independent concept identity)
CREATE TABLE concepts (
    id INT AUTO_INCREMENT PRIMARY KEY,
    subject_id INT NOT NULL,
    slug VARCHAR(150) NOT NULL,
    name VARCHAR(150) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY unique_concepts_subject_slug (subject_id, slug),
    FULLTEXT KEY fulltext_concepts_name (name),
    CONSTRAINT check_concepts_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c')),
    CONSTRAINT fk_concepts_subject
        FOREIGN KEY (subject_id) REFERENCES subjects(id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5. Concept Definitions (Per-model What/Why definitions so models can be compared)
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
        ON DELETE CASCADE
        ON UPDATE RESTRICT,
    CONSTRAINT fk_concept_definitions_model
        FOREIGN KEY (model_id) REFERENCES ai_models(id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6. Concept Model Expansions (Independent downward/upward expansion state per model)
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
        ON DELETE CASCADE
        ON UPDATE RESTRICT,
    CONSTRAINT fk_cme_model
        FOREIGN KEY (model_id) REFERENCES ai_models(id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 7. Concept Components (M:N DAG scoped by model_id so each model has its own version of the DAG)
CREATE TABLE concept_components (
    parent_concept_id INT NOT NULL,
    child_concept_id INT NOT NULL,
    model_id INT NOT NULL,
    PRIMARY KEY (parent_concept_id, child_concept_id, model_id),
    INDEX index_concept_components_child_parent_model (child_concept_id, parent_concept_id, model_id),
    CONSTRAINT check_concept_components_no_self_loop CHECK (parent_concept_id <> child_concept_id),
    CONSTRAINT fk_concept_components_parent
        FOREIGN KEY (parent_concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE
        ON UPDATE RESTRICT,
    CONSTRAINT fk_concept_components_child
        FOREIGN KEY (child_concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE
        ON UPDATE RESTRICT,
    CONSTRAINT fk_concept_components_model
        FOREIGN KEY (model_id) REFERENCES ai_models(id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 8. Purpose Tags (Predefined lookup table for why a component is used)
CREATE TABLE purpose_tags (
    id INT AUTO_INCREMENT PRIMARY KEY,
    slug VARCHAR(80) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    CONSTRAINT check_purpose_tags_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 9. Relation Purposes (Optional M:N explanations tied to a model's edge)
CREATE TABLE relation_purposes (
    parent_concept_id INT NOT NULL,
    child_concept_id INT NOT NULL,
    model_id INT NOT NULL,
    purpose_tag_id INT NOT NULL,
    explanation TEXT NULL,
    PRIMARY KEY (parent_concept_id, child_concept_id, model_id, purpose_tag_id),
    CONSTRAINT fk_relation_purposes_component
        FOREIGN KEY (parent_concept_id, child_concept_id, model_id)
        REFERENCES concept_components(parent_concept_id, child_concept_id, model_id)
        ON DELETE CASCADE
        ON UPDATE RESTRICT,
    CONSTRAINT fk_relation_purposes_tag
        FOREIGN KEY (purpose_tag_id) REFERENCES purpose_tags(id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 10. Parameter Types (Lookup table grouped into LEARN | APPLY | METRIC)
CREATE TABLE parameter_types (
    id INT AUTO_INCREMENT PRIMARY KEY,
    slug VARCHAR(80) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    parameter_group ENUM('LEARN', 'APPLY', 'METRIC') NOT NULL DEFAULT 'APPLY',
    description VARCHAR(255) NULL,
    CONSTRAINT check_parameter_types_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 11. Concept Parameters (1:N extensible factual properties on a concept)
CREATE TABLE concept_parameters (
    id INT AUTO_INCREMENT PRIMARY KEY,
    concept_id INT NOT NULL,
    parameter_type_id INT NOT NULL,
    value TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX index_concept_parameters_concept_type (concept_id, parameter_type_id),
    CONSTRAINT fk_concept_parameters_concept
        FOREIGN KEY (concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE
        ON UPDATE RESTRICT,
    CONSTRAINT fk_concept_parameters_parameter_type
        FOREIGN KEY (parameter_type_id) REFERENCES parameter_types(id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 12. Concept Aliases (1:N abbreviations & alternate names populated during Define)
CREATE TABLE concept_aliases (
    id INT AUTO_INCREMENT PRIMARY KEY,
    concept_id INT NOT NULL,
    alias VARCHAR(120) NOT NULL,
    UNIQUE KEY unique_concept_aliases_concept_alias (concept_id, alias),
    INDEX index_concept_aliases_alias (alias),
    CONSTRAINT fk_concept_aliases_concept
        FOREIGN KEY (concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ============================================================
-- VIEWS: Application Read Patterns
-- ============================================================

-- 1. Flattened concept catalog with dynamically computed full_slug (3NF)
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

-- 2. Bidirectional DAG edges with model_id and optional purpose tags & explanations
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

-- 3. Crystallized parameters for each concept
CREATE OR REPLACE VIEW v_concept_parameters AS
SELECT
    cp.id AS parameter_id,
    cp.concept_id,
    c.name AS concept_name,
    pt.slug AS parameter_type_slug,
    pt.name AS parameter_type_name,
    pt.parameter_group,
    cp.value,
    cp.created_at
FROM concept_parameters cp
JOIN concepts c ON cp.concept_id = c.id
JOIN parameter_types pt ON cp.parameter_type_id = pt.id;
