# 02 — Database Design

See [schema.sql](../schema.sql) for the full DDL and [ER_DIAGRAM.md](../ER_DIAGRAM.md) for the visual diagram.

## Change Log (What & Why)

1. **Created initial MySQL schema and seed data (`be25666`)**
   - **What**: Added `categories`, `subjects`, `concepts`, `concept_components`, `parameter_types`, `concept_parameters`, plus initial user tables and `seed.sql`.
   - **Why**: Established a 3NF relational foundation. Used a 3-level taxonomy (`Category → Subject → Concept`) with `UNIQUE(subject_id, slug)` to prevent homonym collisions (e.g., *Index* in *Databases* vs. *Finance*). Kept both `slug` (with lowercase kebab-case `CHECK` constraint) and `name` so deduplication is punctuation-proof while acronyms/symbols (`"SQL Joins"`, `"C++"`) display accurately. Separated `parameter_types` as a lookup table to prevent typos, avoid repeating descriptions, and power predefined UI buttons.

2. **Added Mermaid ER diagram (`bfa91e3`)**
   - **What**: Created [ER_DIAGRAM.md](../ER_DIAGRAM.md) with all tables, keys, and cardinalities.
   - **Why**: Enables instant visual inspection of the schema directly in VS Code and GitHub alongside DBeaver.

3. **Scoped schema to the core public concept DAG (`8e93d02`)**
   - **What**: Removed user-specific tables (`users`, `user_contexts`, `user_context_concepts`, `user_mastery`, `concept_requests`) from `schema.sql`, `seed.sql`, and `ER_DIAGRAM.md`.
   - **Why**: Keeps the initial implementation focused on the shared factual knowledge graph before layering on personal user context.

4. **Removed `sort_order` from `concept_components` (`a2fd397`)**
   - **What**: Dropped the `sort_order` column from `concept_components`.
   - **Why**: In a compositional DAG, hierarchy depth already expresses dependency; sibling components are an unordered set.

5. **Added `purpose_tags` and `relation_purposes` (`149963c`)**
   - **What**: Added a `purpose_tags` lookup table (e.g., *Faster*, *Robust*, *Scalable*) and `relation_purposes` linking `concept_components` edges to `purpose_tags` with an optional `explanation`.
   - **Why**: Allows a single parent→child relationship to document multiple tagged reasons why it exists, while keeping explanations in a separate optional table so normal DAG traversals stay fast.

6. **Switched `concept_components` to a composite primary key (`ed4e656`)**
   - **What**: Removed the surrogate `id` from `concept_components` in favor of `PRIMARY KEY (parent_concept_id, child_concept_id)`, and updated `relation_purposes` to use a composite FK `(parent_concept_id, child_concept_id)` with `PRIMARY KEY (parent_concept_id, child_concept_id, purpose_tag_id)`.
   - **Why**: Eliminates the redundant surrogate key and extra unique index, aligns with InnoDB's clustered primary key, and makes queries/inserts on `relation_purposes` directly readable without looking up an edge ID.

7. **Added reverse index `idx_cc_child_parent` and 3 `VIEW`s (`33dfa90`)**
   - **What**: Added `INDEX idx_cc_child_parent (child_concept_id, parent_concept_id)` on `concept_components` and created `v_concept_catalog` (with `CONCAT_WS('/', ...)` `full_slug`), `v_concept_relations`, and `v_concept_parameters`.
   - **Why**: Supports the focal-node ("hourglass") UI that traverses both upward (parents) and downward (children) from a selected concept, while keeping `full_slug` computed dynamically in 3NF and avoiding repeated multi-table joins.

8. **Made MySQL defaults explicit in `schema.sql` (`4f2595e`)**
   - **What**: Added explicit `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci` to every table and explicit `ON UPDATE RESTRICT` alongside every `ON DELETE` foreign key rule.
   - **Why**: Avoids relying on implicit server defaults so the schema behaves identically across any MySQL environment.

9. **Added `concept_aliases` table and `FULLTEXT` candidate search (`70d6bfc`)**
   - **What**: Added `concept_aliases` (1:N from `concepts`) populated during Stage 2 (`defineConcept`) with zero extra LLM calls, and updated search/resolve to match aliases and MySQL `FULLTEXT`.
   - **Why**: Lets abbreviations like `"DB"` or `"FK"` match existing concepts immediately in MySQL without calling Gemini.

10. **Added separate upward expansion tracking (`parent_expansion_status`) (`5a2c235`)**
    - **What**: Added `parent_expansion_status ENUM('UNEXPANDED', 'EXPANDING', 'EXPANDED', 'ROOT')` to `concepts` and `v_concept_catalog`, plus `POST /api/concepts/{id}/expand-up` and the **Expand Parents** button in the UI.
    - **Why**: Keeps upward (*"what is this a part of?"*) and downward (*"what makes this up?"*) expansions independent so navigating from one direction never wastes LLM tokens on the other.

11. **Grouped `parameter_types` into 3 lenses (`LEARN | APPLY | METRIC`)**
    - **What**: Added `parameter_group ENUM('LEARN', 'APPLY', 'METRIC')` to `parameter_types` and `v_concept_parameters`, enforced the enum in `suggestParameters`, and grouped parameters in the UI.
    - **Why**: Separates study metadata, practical usage (tradeoffs/pitfalls), and objective metrics so Gemini doesn't confuse architectural sub-concepts with parameters.
