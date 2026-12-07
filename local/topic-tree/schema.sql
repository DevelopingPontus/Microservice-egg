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
    sort_order INT NOT NULL DEFAULT 0,
    PRIMARY KEY (parent_concept_id, child_concept_id),
    CONSTRAINT chk_no_self_loop CHECK (parent_concept_id <> child_concept_id),
    CONSTRAINT fk_cc_parent
        FOREIGN KEY (parent_concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_cc_child
        FOREIGN KEY (child_concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE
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

-- ============================================================
-- PRIVATE LAYER: User-Specific Data
-- ============================================================

-- 7. Users
CREATE TABLE users (
    id INT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(100) NOT NULL UNIQUE,
    plan ENUM('FREE', 'PRO') NOT NULL DEFAULT 'FREE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 8. User Contexts (Structured private 5W goal form)
CREATE TABLE user_contexts (
    id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    title VARCHAR(150) NOT NULL,
    objective TEXT NOT NULL,
    private_who VARCHAR(255) NULL,
    private_where VARCHAR(255) NULL,
    due_date DATETIME NULL,
    private_when_note VARCHAR(255) NULL,
    private_notes TEXT NULL,
    status ENUM('ACTIVE', 'COMPLETED', 'ARCHIVED') NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_uctx_user
        FOREIGN KEY (user_id) REFERENCES users(id)
        ON DELETE CASCADE
);

-- 9. User Context Concepts (M:N hook-ins from a private context to public concepts)
CREATE TABLE user_context_concepts (
    user_context_id INT NOT NULL,
    concept_id INT NOT NULL,
    added_by ENUM('MANUAL', 'AI') NOT NULL DEFAULT 'MANUAL',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_context_id, concept_id),
    CONSTRAINT fk_ucc_context
        FOREIGN KEY (user_context_id) REFERENCES user_contexts(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_ucc_concept
        FOREIGN KEY (concept_id) REFERENCES concepts(id)
        ON DELETE RESTRICT
);

-- 10. User Mastery (The user's "Peaks" — concepts already known)
CREATE TABLE user_mastery (
    user_id INT NOT NULL,
    concept_id INT NOT NULL,
    mastered_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, concept_id),
    CONSTRAINT fk_um_user
        FOREIGN KEY (user_id) REFERENCES users(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_um_concept
        FOREIGN KEY (concept_id) REFERENCES concepts(id)
        ON DELETE CASCADE
);

-- ============================================================
-- CONTROL / AUDIT LAYER
-- ============================================================

-- 11. Concept Requests (Cooldown enforcement & duplicate-catch audit log)
CREATE TABLE concept_requests (
    id INT AUTO_INCREMENT PRIMARY KEY,
    user_id INT NOT NULL,
    requested_term VARCHAR(150) NOT NULL,
    outcome ENUM('MATCHED_EXISTING', 'CREATED', 'DECLINED') NOT NULL,
    resolved_concept_id INT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_cr_user_created (user_id, created_at),
    CONSTRAINT fk_cr_user
        FOREIGN KEY (user_id) REFERENCES users(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_cr_concept
        FOREIGN KEY (resolved_concept_id) REFERENCES concepts(id)
        ON DELETE SET NULL
);
