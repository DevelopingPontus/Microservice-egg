-- ============================================================
-- Concepts Explorer — MySQL 8+ Schema (Explicit Defaults)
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

-- 1. Categories (Top-level domains, e.g., Computer Science, Biology)
CREATE TABLE categories (
    id INT AUTO_INCREMENT PRIMARY KEY,
    slug VARCHAR(120) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    -- REGEXP_LIKE(value, pattern, 'c'): checks regex match; 'c' forces case-sensitive matching
    -- Pattern: ^[a-z0-9]+ (starts with lowercase letters/digits) + (-[a-z0-9]+)*$ (optional hyphenated words to end)
    CONSTRAINT check_categories_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2. Subjects (Sub-domains, e.g., Databases, Networking)
CREATE TABLE subjects (
    id INT AUTO_INCREMENT PRIMARY KEY,
    category_id INT NOT NULL,
    slug VARCHAR(120) NOT NULL,
    name VARCHAR(120) NOT NULL,
    UNIQUE KEY unique_subjects_category_slug (category_id, slug),
    -- Enforces lowercase kebab-case slug (same REGEXP_LIKE rule as categories)
    CONSTRAINT check_subjects_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c')),
    CONSTRAINT fk_subjects_category
        FOREIGN KEY (category_id) REFERENCES categories(id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 3. Concepts (Shared, context-free factual nodes)
CREATE TABLE concepts (
    id INT AUTO_INCREMENT PRIMARY KEY,
    subject_id INT NOT NULL,
    slug VARCHAR(150) NOT NULL,
    name VARCHAR(150) NOT NULL,
    definition TEXT NULL,
    purpose TEXT NULL,
    expansion_status ENUM('UNEXPANDED', 'EXPANDING', 'EXPANDED', 'LEAF')
        NOT NULL DEFAULT 'UNEXPANDED',
    parent_expansion_status ENUM('UNEXPANDED', 'EXPANDING', 'EXPANDED', 'ROOT')
        NOT NULL DEFAULT 'UNEXPANDED',
    -- CURRENT_TIMESTAMP: built-in function returning the current date & time on row insert
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY unique_concepts_subject_slug (subject_id, slug),
    FULLTEXT KEY fulltext_concepts_name_definition (name, definition),
    -- Enforces lowercase kebab-case slug (case-sensitive 'c' mode)
    CONSTRAINT check_concepts_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c')),
    CONSTRAINT fk_concepts_subject
        FOREIGN KEY (subject_id) REFERENCES subjects(id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 4. Concept Components (M:N DAG — what child concepts make up a parent concept)
CREATE TABLE concept_components (
    parent_concept_id INT NOT NULL,
    child_concept_id INT NOT NULL,
    PRIMARY KEY (parent_concept_id, child_concept_id),
    INDEX index_concept_components_child_parent (child_concept_id, parent_concept_id),
    -- <> is the standard SQL "not equal to" operator; prevents a concept from linking to itself
    CONSTRAINT check_concept_components_no_self_loop CHECK (parent_concept_id <> child_concept_id),
    CONSTRAINT fk_concept_components_parent
        FOREIGN KEY (parent_concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE
        ON UPDATE RESTRICT,
    CONSTRAINT fk_concept_components_child
        FOREIGN KEY (child_concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5. Purpose Tags (Predefined lookup table for why a component is used, e.g., faster, robust)
CREATE TABLE purpose_tags (
    id INT AUTO_INCREMENT PRIMARY KEY,
    slug VARCHAR(80) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    -- Enforces lowercase kebab-case slug (case-sensitive 'c' mode)
    CONSTRAINT check_purpose_tags_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6. Relation Purposes (Optional M:N explanations linking a concept_component edge to purpose_tags)
CREATE TABLE relation_purposes (
    parent_concept_id INT NOT NULL,
    child_concept_id INT NOT NULL,
    purpose_tag_id INT NOT NULL,
    explanation TEXT NULL,
    PRIMARY KEY (parent_concept_id, child_concept_id, purpose_tag_id),
    CONSTRAINT fk_relation_purposes_component
        FOREIGN KEY (parent_concept_id, child_concept_id)
        REFERENCES concept_components(parent_concept_id, child_concept_id)
        ON DELETE CASCADE
        ON UPDATE RESTRICT,
    CONSTRAINT fk_relation_purposes_tag
        FOREIGN KEY (purpose_tag_id) REFERENCES purpose_tags(id)
        ON DELETE RESTRICT
        ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 7. Parameter Types (Predefined lookup table for crystallized concept attributes)
CREATE TABLE parameter_types (
    id INT AUTO_INCREMENT PRIMARY KEY,
    slug VARCHAR(80) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    parameter_group ENUM('LEARN', 'APPLY', 'METRIC') NOT NULL DEFAULT 'APPLY',
    description VARCHAR(255) NULL,
    -- Enforces lowercase kebab-case slug (case-sensitive 'c' mode)
    CONSTRAINT check_parameter_types_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 8. Concept Parameters (1:N extensible factual properties on a concept)
CREATE TABLE concept_parameters (
    id INT AUTO_INCREMENT PRIMARY KEY,
    concept_id INT NOT NULL,
    parameter_type_id INT NOT NULL,
    value TEXT NOT NULL,
    -- CURRENT_TIMESTAMP: built-in function returning the current date & time on row insert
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

-- 9. Concept Aliases (1:N abbreviations & alternate names populated during Define)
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
    -- CONCAT_WS(sep, a, b, c): "Concatenate With Separator"; joins values with '/' and skips NULLs
    CONCAT_WS('/', cat.slug, s.slug, c.slug) AS full_slug,
    c.slug AS concept_slug,
    c.name AS concept_name,
    c.definition,
    c.purpose,
    c.expansion_status,
    c.parent_expansion_status,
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

-- 2. Bidirectional DAG edges with optional purpose tags & explanations
CREATE OR REPLACE VIEW v_concept_relations AS
SELECT
    cc.parent_concept_id,
    p.name AS parent_name,
    p.slug AS parent_slug,
    cc.child_concept_id,
    ch.name AS child_name,
    ch.slug AS child_slug,
    pt.slug AS purpose_tag_slug,
    pt.name AS purpose_tag_name,
    rp.explanation
FROM concept_components cc
JOIN concepts p ON cc.parent_concept_id = p.id
JOIN concepts ch ON cc.child_concept_id = ch.id
LEFT JOIN relation_purposes rp
    ON rp.parent_concept_id = cc.parent_concept_id
   AND rp.child_concept_id = cc.child_concept_id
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
