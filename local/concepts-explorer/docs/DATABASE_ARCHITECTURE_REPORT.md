# Database Architecture & Design Report — Concepts Explorer

## 1. Overview

**Concepts Explorer** stores factual, context-free knowledge as a reusable **Directed Acyclic Graph (DAG)** in **MySQL 8.4 (InnoDB)**. Rather than regenerating identical breakdowns with an LLM, each concept, its parent/child composition, optional relation explanations, aliases, and typed properties are stored once in a normalized relational schema (**9 tables, 3 views**).

All tables explicitly declare `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci` so ACID transactions, foreign keys, clustered primary keys, and case-insensitive uniqueness behave identically across environments.

![Full 9-Table ER Diagram](./diagrams/er-diagram.png)

---

## 2. Normalization (3NF / BCNF)

The schema is normalized to **Third Normal Form (3NF)** to eliminate update, insert, and delete anomalies:

![Slide 1 — Taxonomy, Homonym Separation & Dynamic View](./diagrams/slide-1-taxonomy.png)

- **Taxonomy Hierarchy (`categories` → `subjects` → `concepts`, 1:N)**:
  - Category and subject names are stored once instead of repeated on every concept row.
  - Scoping concepts by `UNIQUE(subject_id, slug)` allows homonyms across domains (e.g., `computer-science/databases/index` vs. `computer-science/information-retrieval/index`) while preventing duplicates within the same subject.
- **Dynamic `full_slug` via `VIEW` (`v_concept_catalog`)**:
  - Instead of storing a redundant `full_slug` column on `concepts` (which would violate 3NF and go stale if a category or subject slug changed), `v_concept_catalog` computes `CONCAT_WS('/', cat.slug, s.slug, c.slug)` dynamically on read.
- **Controlled Lookup Tables (`purpose_tags`, `parameter_types`)**:
  - Separating tag and parameter metadata into lookup tables prevents typos and near-duplicate strings, avoids repeating descriptions across thousands of rows, and lets both tables grow organically while keeping references normalized by integer FK.
- **Keeping Both `slug` and `name`**:
  - Valid in 3NF/BCNF because `name` is not losslessly derivable from `slug` (e.g., acronyms like `SQL`, `BM25`, or symbols like `C++` cannot be reconstructed from a kebab-case slug). `slug` provides punctuation-proof deduplication and clean URLs, while `name` preserves accurate display formatting.
- **Separate `concept_aliases` (1:N)**:
  - Stores zero-to-many abbreviations/synonyms (`DB`, `RDBMS`, `FK`) in atomic rows (1NF/3NF) rather than a comma-separated string column on `concepts`.

---

## 3. Graph Modeling & Indexing Strategy

![Slide 3 — Bidirectional Focal-Node DAG & Atomic Expansion Locks](./diagrams/slide-3-bidirectional-dag.png)

![Slide 2 — Instant Search & Alias Lookup](./diagrams/slide-2-search-aliases.png)

- **M:N Self-Referencing DAG (`concept_components`)**:
  - Uses a natural composite `PRIMARY KEY (parent_concept_id, child_concept_id)` instead of a redundant surrogate ID, preventing duplicate edges and clustering downward lookups (*"what makes up X?"*) in InnoDB's primary B-Tree.
- **Bidirectional Traversal (`index_concept_components_child_parent`)**:
  - Because composite B-Tree indexes follow the **Leftmost Prefix Rule**, `PRIMARY KEY (parent_concept_id, child_concept_id)` accelerates downward queries (`WHERE parent_concept_id = ?`) but not upward queries (`WHERE child_concept_id = ?`).
  - Adding the mirrored `INDEX (child_concept_id, parent_concept_id)` ensures both directions of the focal-node ("hourglass") UI are B-Tree indexed.
- **Search Indexes**:
  - `FULLTEXT KEY fulltext_concepts_name_definition (name, definition)` supports multi-word natural-language candidate retrieval ranked by relevance.
  - `INDEX index_concept_aliases_alias (alias)` enables instant abbreviation lookups (`WHERE alias LIKE :pattern`) in MySQL with zero AI calls.

---

## 4. Key Design Choices & Motivations

![Slide 4 — Optional Tagged Relation Explanations](./diagrams/slide-4-relation-purposes.png)

![Slide 5 — Grouped Crystallized Properties](./diagrams/slide-5-grouped-properties.png)

- **Strict Slug Format (`CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c'))`)**:
  - Although `utf8mb4_unicode_ci` makes uniqueness checks case-insensitive, it would still allow uppercase characters on initial insert. The `'c'` flag forces case-sensitive regex validation inside the `CHECK` constraint so every stored slug is strictly lowercase kebab-case.
- **No `sort_order` on `concept_components`**:
  - Compositional concepts represent an unordered set of building blocks; hierarchy depth already expresses dependency.
- **Self-Loop Guard (`CHECK (parent_concept_id <> child_concept_id)`)**:
  - Blocks trivial self-loops (`A → A`) at the database boundary. Multi-hop recursive reads (`WITH RECURSIVE`) are bounded by depth (`depth < 5`) so mutual cluster concepts (e.g., `Index ↔ Term`) never cause infinite loops.
- **Optional Relation Explanations (`relation_purposes`)**:
  - Kept in a separate table with a 3-column composite PK `(parent_concept_id, child_concept_id, purpose_tag_id)` and composite FK to `concept_components`. One edge can carry multiple tagged explanations (*Faster* + *Scalable*), while normal DAG traversals pay zero join overhead unless `v_concept_relations` (`LEFT JOIN`) is queried.
- **Independent Expansion Locks (`expansion_status`, `parent_expansion_status`)**:
  - Two separate `ENUM` columns track downward (`LEAF`) and upward (`ROOT`) expansion independently. An atomic `UPDATE ... SET expansion_status = 'EXPANDING' WHERE id = :id AND expansion_status = 'UNEXPANDED'` acts as a lightweight concurrency lock so parallel requests never expand the same concept twice.
- **3-Lens Parameter Grouping (`parameter_group ENUM('LEARN', 'APPLY', 'METRIC')`)**:
  - Classifies attributes into study metadata (`LEARN`), practical usage/tradeoffs (`APPLY`), and objective metrics (`METRIC`), preventing architectural sub-concepts from leaking into `concept_parameters`.
- **Reusable Read Views (`v_concept_catalog`, `v_concept_relations`, `v_concept_parameters`)**:
  - Encapsulate recurring multi-table joins in MySQL for consistency and DRY SQL across both DBeaver and Spring Boot `JdbcClient`.

---

## 5. Security & Referential Integrity (Defense in Depth)

![Slide 6 — Security & Access Control](./diagrams/slide-6-security.png)

1. **Least-Privilege Database Roles (`security.sql`)**:
   - `concepts_explorer_app` is granted only `SELECT, INSERT, UPDATE, DELETE` on `concepts_explorer.*` — no `DROP`, `ALTER`, `CREATE`, or cross-database privileges.
   - `concepts_explorer_readonly` is granted `SELECT` only for safe reporting/inspection.
   - Schema DDL (`schema.sql`) is executed only by an admin account, never by the running application.
2. **SQL Injection Prevention**:
   - All application queries use Spring `JdbcClient` with explicit named parameters (`:param`), ensuring user input is bound strictly as data and never parsed as SQL.
   - Because SQL cannot parameterize `ORDER BY` column names, dynamic sorting uses a hardcoded Java `switch` allowlist.
3. **Referential Integrity (`FOREIGN KEY` Actions)**:
   - `ON DELETE RESTRICT` protects parent/lookup tables (`categories`, `subjects`, `purpose_tags`, `parameter_types`) from accidental deletion while referenced.
   - `ON DELETE CASCADE` automatically purges dependent rows (`concept_components`, `relation_purposes`, `concept_parameters`, `concept_aliases`) when a concept is deleted, guaranteeing zero orphaned records.
   - `ON UPDATE RESTRICT` is declared explicitly on all foreign keys to guard against accidental primary-key edits.
4. **Credential Hygiene & Error Boundaries**:
   - Database passwords and API keys are injected via environment variables (`.env` gitignored).
   - `spring.web.error.include-stacktrace=never` prevents internal SQL or stack details from leaking to clients.
