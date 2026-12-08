# 02 — Database Design & Motivations

See [schema.sql](../schema.sql) for the full DDL and [ER_DIAGRAM.md](../ER_DIAGRAM.md) for the visual diagram.

## Current Schema (8 Tables, 3NF)
1. **`categories`** — Top-level domains (`id`, `slug UNIQUE`, `name`).
2. **`subjects`** — Sub-domains (`id`, `category_id FK`, `slug`, `name`, `UNIQUE(category_id, slug)`).
3. **`concepts`** — Factual knowledge nodes (`id`, `subject_id FK`, `slug`, `name`, `definition`, `purpose`, `expansion_status`, `created_at`).
4. **`concept_components`** — M:N DAG edges (`id`, `parent_concept_id FK`, `child_concept_id FK`, `UNIQUE(parent_concept_id, child_concept_id)`).
5. **`purpose_tags`** — Controlled lookup table of relationship qualities (`id`, `slug UNIQUE`, `name`, e.g., *Faster*, *Robust*, *Scalable*).
6. **`relation_purposes`** — Optional M:N explanations linking a `concept_component` edge to `purpose_tags` (`(concept_component_id, purpose_tag_id)`, `explanation`).
7. **`parameter_types`** — Controlled lookup table of predefined concept parameters (`id`, `slug UNIQUE`, `name`, `description`).
8. **`concept_parameters`** — 1:N extensible factual attributes on a concept (`id`, `concept_id FK`, `parameter_type_id FK`, `value`, `created_at`).

## Key Design Decisions & Motivations

### 1. Compositional Concepts instead of Procedural Steps
- **Decision**: Model `concepts` as *"what makes up X"* rather than *"how to do X step-by-step"*.
- **Motivation**: Concepts are universal and reusable across users, whereas procedural steps vary by personal context. Using `concept`, `definition`, and `purpose` also steers LLMs away from vague essay sections.

### 2. Three-Level Taxonomy (`Category → Subject → Concept`)
- **Decision**: Group concepts under `subjects`, which belong to `categories`, with `UNIQUE(subject_id, slug)`.
- **Motivation**: Prevents homonym collisions (e.g., *Index* in *Databases* vs. *Finance*, or *Tree* in *Computer Science* vs. *Biology*) and narrows search scope cleanly.

### 3. Keeping Both `slug` and `name` + Lowercase `CHECK` Constraint
- **Decision**: Store both `slug` (enforced lowercase kebab-case via `REGEXP_LIKE(..., 'c')`) and `name` (mixed-case display label).
- **Motivation**: Slugs guarantee punctuation-proof deduplication (`"B-Tree"` == `"B Tree"`) and clean URLs, while `name` preserves acronyms and symbols (`"SQL Joins"`, `"C++"`) that cannot be losslessly unpacked from a slug. This remains valid 3NF/BCNF.

### 4. Pure M:N DAG without `sort_order`
- **Decision**: Removed `sort_order` from `concept_components`.
- **Motivation**: In a compositional DAG, hierarchy depth expresses dependency; sibling components are an unordered set.

### 5. Surrogate `id` on `concept_components` + Optional `relation_purposes`
- **Decision**: Added `id` to `concept_components` (retaining `UNIQUE(parent_concept_id, child_concept_id)`) so `relation_purposes` can reference an edge via a single-column FK.
- **Motivation**: Allows one relationship to serve multiple tagged purposes (e.g., *Faster* + *Scalable*) while keeping `relation_purposes` completely optional so standard DAG traversals do not pay any join overhead.

### 6. Lookup Tables (`parameter_types`, `purpose_tags`)
- **Decision**: Normalized parameter types and purpose tags into dedicated lookup tables with `ON DELETE RESTRICT`.
- **Motivation**: Prevents typos/inconsistent strings, avoids repeating descriptions (3NF), and directly powers predefined UI buttons.

## Change Log
- **Initial (`be25666`)**: Created 11-table schema with public DAG + private user layer.
- **ER Diagram (`bfa91e3`)**: Added Mermaid ER diagram in `ER_DIAGRAM.md`.
- **Scope Refinement (`8e93d02`)**: Deferred user-specific tables to focus on the 6-table public DAG.
- **DAG Cleanup (`a2fd397`)**: Removed `sort_order` from `concept_components`.
- **Edge Explanations (`149963c`)**: Added `purpose_tags` and `relation_purposes` with surrogate `id` on `concept_components`.
