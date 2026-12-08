CREATE DATABASE IF NOT EXISTS topic_tree
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE topic_tree;

-- ============================================================
-- PUBLIC LAYER: Shared, Context-Free Knowledge Graph
-- ============================================================

-- 1. Categories (Top-level domains, e.g., Computer Science, Biology)
CREATE TABLE categories (
    id INT AUTO_INCREMENT PRIMARY KEY,
    slug VARCHAR(120) NOT NULL UNIQUE,
    name VARCHAR(120) NOT NULL,
    CONSTRAINT chk_categories_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c'))
);

-- 2. Subjects (Sub-domains, e.g., Databases, Networking)
CREATE TABLE subjects (
    id INT AUTO_INCREMENT PRIMARY KEY,
    category_id INT NOT NULL,
    slug VARCHAR(120) NOT NULL,
    name VARCHAR(120) NOT NULL,
    UNIQUE KEY uq_subject_category_slug (category_id, slug),
    CONSTRAINT chk_subjects_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c')),
    CONSTRAINT fk_subjects_category
        FOREIGN KEY (category_id) REFERENCES categories(id)
        ON DELETE RESTRICT
);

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
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uq_concept_subject_slug (subject_id, slug),
    FULLTEXT KEY ft_concepts_name_def (name, definition),
    CONSTRAINT chk_concepts_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c')),
    CONSTRAINT fk_concepts_subject
        FOREIGN KEY (subject_id) REFERENCES subjects(id)
        ON DELETE RESTRICT
);

-- 4. Concept Components (M:N DAG — what child concepts make up a parent concept)
CREATE TABLE concept_components (
    parent_concept_id INT NOT NULL,
    child_concept_id INT NOT NULL,
    PRIMARY KEY (parent_concept_id, child_concept_id),
    CONSTRAINT chk_no_self_loop CHECK (parent_concept_id <> child_concept_id),
    CONSTRAINT fk_cc_parent
        FOREIGN KEY (parent_concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_cc_child
        FOREIGN KEY (child_concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE
);

-- 5. Purpose Tags (Predefined lookup table for why a component is used, e.g., faster, robust)
CREATE TABLE purpose_tags (
    id INT AUTO_INCREMENT PRIMARY KEY,
    slug VARCHAR(80) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    CONSTRAINT chk_purpose_tags_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c'))
);

-- 6. Relation Purposes (Optional M:N explanations linking a concept_component edge to purpose_tags)
CREATE TABLE relation_purposes (
    parent_concept_id INT NOT NULL,
    child_concept_id INT NOT NULL,
    purpose_tag_id INT NOT NULL,
    explanation TEXT NULL,
    PRIMARY KEY (parent_concept_id, child_concept_id, purpose_tag_id),
    CONSTRAINT fk_rp_component
        FOREIGN KEY (parent_concept_id, child_concept_id)
        REFERENCES concept_components(parent_concept_id, child_concept_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_rp_tag
        FOREIGN KEY (purpose_tag_id) REFERENCES purpose_tags(id)
        ON DELETE RESTRICT
);

-- 5. Parameter Types (Predefined lookup table for crystallized concept attributes)
CREATE TABLE parameter_types (
    id INT AUTO_INCREMENT PRIMARY KEY,
    slug VARCHAR(80) NOT NULL UNIQUE,
    name VARCHAR(100) NOT NULL,
    description VARCHAR(255) NULL,
    CONSTRAINT chk_parameter_types_slug
        CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c'))
);

-- 6. Concept Parameters (1:N extensible factual properties on a concept)
CREATE TABLE concept_parameters (
    id INT AUTO_INCREMENT PRIMARY KEY,
    concept_id INT NOT NULL,
    parameter_type_id INT NOT NULL,
    value TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_cp_concept_type (concept_id, parameter_type_id),
    CONSTRAINT fk_cp_concept
        FOREIGN KEY (concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_cp_parameter_type
        FOREIGN KEY (parameter_type_id) REFERENCES parameter_types(id)
        ON DELETE RESTRICT
);
