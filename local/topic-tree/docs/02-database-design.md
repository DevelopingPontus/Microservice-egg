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
   - **What**: Added a surrogate `id` to `concept_components` (keeping `UNIQUE(parent_concept_id, child_concept_id)`), a `purpose_tags` lookup table (e.g., *Faster*, *Robust*, *Scalable*), and `relation_purposes` (`concept_component_id`, `purpose_tag_id`, `explanation`).
   - **Why**: Allows a single parent→child relationship to document multiple tagged reasons why it exists, while keeping explanations in a separate optional table so normal DAG traversals stay fast.
