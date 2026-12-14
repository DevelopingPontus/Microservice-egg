# Presentation Slide Diagrams — Database Focus

Each slide isolates **only the tables, keys, indexes, constraints, and views** that enable a specific feature, ready to pair beside a live UI GIF.

---

## Slide 1 — Taxonomy, Homonym Separation & `full_slug` View

- **`categories → subjects → concepts` (`1:N`)**: Normalized 3NF structure for organizing concepts without duplicating category/subject data, enabling deterministic paths like `computer-science/databases/index`.
- **`UNIQUE(subject_id, slug)`**: Allows homonyms across different subjects (e.g., `finance/investing/index` does not conflict with `computer-science/databases/index`) while still blocking duplicates inside the same subject.
- **`CHECK (REGEXP_LIKE(slug, '^[a-z0-9]+(-[a-z0-9]+)*$', 'c'))`** *(on all slug columns)*: Enforces lowercase kebab-case (`a-z`, `0-9`, single `-` between words) using case-sensitive `'c'` mode despite the table's `_ci` collation.
- **`v_concept_catalog` (`CONCAT_WS('/', ...)`)**: Dynamically assembles `full_slug` from the live columns of all three tables—so if any category, subject, or concept slug changes, it is always up to date with zero duplicated path storage.

```mermaid
erDiagram
    categories {
        INT id PK
        VARCHAR slug UK "CHECK lowercase kebab-case"
        VARCHAR name
    }
    subjects {
        INT id PK
        INT category_id FK "ON DELETE RESTRICT"
        VARCHAR slug UK "UNIQUE(category_id, slug)"
        VARCHAR name
    }
    concepts {
        INT id PK
        INT subject_id FK "ON DELETE RESTRICT"
        VARCHAR slug UK "UNIQUE(subject_id, slug)"
        VARCHAR name
    }
    v_concept_catalog {
        VARCHAR full_slug "VIEW: CONCAT_WS('/', cat.slug, sub.slug, con.slug)"
        VARCHAR concept_name
        VARCHAR subject_name
        VARCHAR category_name
    }

    categories ||--o{ subjects : "1:N (via category_id)"
    subjects ||--o{ concepts : "1:N (via subject_id)"
    concepts ||--|| v_concept_catalog : "read via VIEW"
```

---

## Slide 2 — Instant Search & Alias Lookup (0 AI Calls)

- **`concept_aliases` + `INDEX(alias)`**: Stores abbreviations and alternate names per concept (e.g., `"DB"` → *Database*) and indexes `alias` so live search finds matches instantly in MySQL without calling the LLM.
- **`FULLTEXT(name, definition)` on `concepts`**: Splits multi-word queries and matches both concept names and definitions, ranking candidates by relevance so existing concepts are found before asking the LLM.
- **`WHERE LIKE` + `ORDER BY` + `LIMIT/OFFSET`**: `LIKE` matches character sequences (substrings), `ORDER BY` sorts results deterministically (by name, subject, or newest), `LIMIT` caps the page size, and `OFFSET` controls pagination (`0` for page 1, `10` for page 2).

```mermaid
erDiagram
    concepts {
        INT id PK
        VARCHAR slug UK
        VARCHAR name "FULLTEXT(name, definition)"
        TEXT definition "FULLTEXT(name, definition)"
        TEXT purpose
    }
    concept_aliases {
        INT id PK
        INT concept_id FK "ON DELETE CASCADE"
        VARCHAR alias "INDEX(alias) — e.g. DB, RDBMS, FK"
    }

    concepts ||--o{ concept_aliases : "1:N (known_as)"
```

---

## Slide 3 — Bidirectional Focal-Node DAG & Atomic Expansion Locks

- **Composite `PRIMARY KEY (parent_concept_id, child_concept_id)`**: Guarantees each parent→child edge is unique while serving as the clustered B-Tree index for fast downward lookups.
- **Reverse `INDEX (child_concept_id, parent_concept_id)`**: Because a composite B-Tree indexes the leftmost column first, this mirrored index enables equally fast upward traversal (*"what is this a part of?"*).
- **`CHECK (parent_concept_id <> child_concept_id)`**: Prevents self-loops (`A → A`, a concept referencing itself).
- **Separate `expansion_status` & `parent_expansion_status` (`ENUM`s)**: Independently tracks whether downward (`LEAF`) and upward (`ROOT`) directions have been explored, while `EXPANDING` serves as an atomic lock so two concurrent requests never expand the same concept twice.

```mermaid
erDiagram
    concepts {
        INT id PK
        VARCHAR name
        ENUM expansion_status "UNEXPANDED | EXPANDING | EXPANDED | LEAF"
        ENUM parent_expansion_status "UNEXPANDED | EXPANDING | EXPANDED | ROOT"
    }
    concept_components {
        INT parent_concept_id PK,FK "PK: fast downward lookup"
        INT child_concept_id PK,FK "INDEX(child, parent): fast upward lookup"
    }

    concepts ||--o{ concept_components : "parent_of (ON DELETE CASCADE)"
    concepts ||--o{ concept_components : "child_of (CHECK parent <> child)"
```

---

## Slide 4 — Optional Tagged Relation Explanations

- **Separate `relation_purposes` table + `LEFT JOIN` in `v_concept_relations`**: Keeps edge explanations optional so normal DAG traversal stays fast, and `LEFT JOIN` still returns connected concepts even when no purpose is defined yet.
- **Composite FK `(parent_concept_id, child_concept_id)` + 3-column PK + `ON DELETE CASCADE`**: Allows multiple tagged purposes per edge (at most one per tag) without needing a surrogate edge ID, and automatically purges explanations if the edge is deleted.
- **`purpose_tags` lookup table (`ON DELETE RESTRICT`)**: Normalizes tags, is sent with the LLM request so existing tags are reused instead of creating near-duplicates, and blocks deleting tags that are still in use.

```mermaid
erDiagram
    concept_components {
        INT parent_concept_id PK,FK
        INT child_concept_id PK,FK
    }
    relation_purposes {
        INT parent_concept_id PK,FK "Composite FK -> concept_components"
        INT child_concept_id PK,FK "ON DELETE CASCADE"
        INT purpose_tag_id PK,FK "ON DELETE RESTRICT"
        TEXT explanation
    }
    purpose_tags {
        INT id PK
        VARCHAR slug UK "CHECK lowercase kebab-case"
        VARCHAR name "e.g. Faster, Robust, Scalable"
    }

    concept_components ||--o{ relation_purposes : "optional 1:N"
    purpose_tags ||--o{ relation_purposes : "1:N lookup"
```

---

## Slide 5 — Grouped Crystallized Properties (`LEARN | APPLY | METRIC`)

- **`concept_parameters` (`1:N`)**: Allows multiple extensible parameters per concept without altering the `concepts` table schema.
- **`parameter_types` lookup table + `ENUM('LEARN', 'APPLY', 'METRIC')`**: Keeps parameter names deterministic and normalized (preventing near-duplicate strings), while the 3-lens `ENUM` steers the LLM toward relevant attributes instead of sub-concepts.
- **`v_concept_parameters` (`VIEW`)**: Saves the 3-table `SELECT` join for reuse across queries, ensuring consistency and following the DRY principle.

```mermaid
erDiagram
    concepts {
        INT id PK
        VARCHAR name
    }
    concept_parameters {
        INT id PK
        INT concept_id FK "ON DELETE CASCADE"
        INT parameter_type_id FK "ON DELETE RESTRICT"
        TEXT value
        TIMESTAMP created_at
    }
    parameter_types {
        INT id PK
        VARCHAR slug UK "CHECK lowercase kebab-case"
        VARCHAR name
        ENUM parameter_group "LEARN | APPLY | METRIC"
        VARCHAR description
    }

    concepts ||--o{ concept_parameters : "1:N"
    parameter_types ||--o{ concept_parameters : "1:N lookup"
```

---

## Slide 6 — Security & Access Control

- **Least-privilege MySQL users (`security.sql`)**: `topic_tree_app` is granted only `SELECT, INSERT, UPDATE, DELETE` on `topic_tree.*` (no `DROP`, `ALTER`, or `CREATE`), while `topic_tree_readonly` is restricted to `SELECT` only—limiting blast radius and keeping DDL under admin control.
- **Parameterized `JdbcClient` queries + `ORDER BY` allowlist**: Prevents SQL injection by binding all user values strictly as data (`:param`), and uses a hardcoded Java `switch` allowlist for `ORDER BY` since SQL cannot parameterize column names.
- **DB-level constraints (`FOREIGN KEY`, `CHECK`, `UNIQUE`, `ENUM`)**: Defense in depth—MySQL itself enforces referential integrity and valid data formats even against application bugs or admin mistakes.

```mermaid
flowchart LR
    App["Spring Boot (JdbcClient)<br/>Parameterized :params + ORDER BY allowlist"]
    AppUser["MySQL: topic_tree_app<br/>GRANT SELECT, INSERT, UPDATE, DELETE<br/>(No DROP / ALTER / CREATE)"]
    ROUser["MySQL: topic_tree_readonly<br/>GRANT SELECT only"]
    DB["topic_tree (InnoDB)<br/>FKs + CHECK + UNIQUE + ENUM"]

    App --> AppUser --> DB
    ROUser --> DB
```
