-- ============================================================
-- One-time Migration: Single-Model -> Multi-Model Schema
-- Attributes all existing definitions, edges, and expansions
-- to the current model (groq / openai/gpt-oss-20b, id = 1).
-- ============================================================
USE concepts_explorer;

CREATE TABLE IF NOT EXISTS ai_models (
    id INT AUTO_INCREMENT PRIMARY KEY,
    provider VARCHAR(60) NOT NULL,
    model_name VARCHAR(120) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY unique_ai_models_provider_name (provider, model_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO ai_models (id, provider, model_name)
VALUES (1, 'groq', 'openai/gpt-oss-20b');

CREATE TABLE IF NOT EXISTS concept_definitions (
    concept_id INT NOT NULL,
    model_id INT NOT NULL,
    definition TEXT NOT NULL,
    purpose TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (concept_id, model_id),
    FULLTEXT KEY fulltext_concept_definitions_def (definition),
    CONSTRAINT fk_concept_definitions_concept FOREIGN KEY (concept_id) REFERENCES concepts(id) ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_concept_definitions_model FOREIGN KEY (model_id) REFERENCES ai_models(id) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO concept_definitions (concept_id, model_id, definition, purpose, created_at)
SELECT id, 1, definition, COALESCE(purpose, ''), created_at
FROM concepts
WHERE definition IS NOT NULL;

CREATE TABLE IF NOT EXISTS concept_model_expansions (
    concept_id INT NOT NULL,
    model_id INT NOT NULL,
    expansion_status ENUM('UNEXPANDED', 'EXPANDING', 'EXPANDED', 'LEAF') NOT NULL DEFAULT 'UNEXPANDED',
    parent_expansion_status ENUM('UNEXPANDED', 'EXPANDING', 'EXPANDED', 'ROOT') NOT NULL DEFAULT 'UNEXPANDED',
    PRIMARY KEY (concept_id, model_id),
    CONSTRAINT fk_cme_concept FOREIGN KEY (concept_id) REFERENCES concepts(id) ON DELETE CASCADE ON UPDATE RESTRICT,
    CONSTRAINT fk_cme_model FOREIGN KEY (model_id) REFERENCES ai_models(id) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

INSERT IGNORE INTO concept_model_expansions (concept_id, model_id, expansion_status, parent_expansion_status)
SELECT id, 1, expansion_status, parent_expansion_status
FROM concepts;
