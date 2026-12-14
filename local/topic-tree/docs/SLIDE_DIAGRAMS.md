# Presentation Slide Diagrams — Database Focus

Each slide isolates **only the tables, keys, indexes, constraints, and views** that enable a specific feature, ready to pair beside a live UI GIF.

---

## Slide 1 — Taxonomy, Homonym Separation & `full_slug` View
*SQL mechanisms: `1:N` hierarchy, `UNIQUE(subject_id, slug)`, case-sensitive `CHECK (REGEXP_LIKE(..., 'c'))`, and `v_concept_catalog` (`CONCAT_WS('/', ...)`).*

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
*SQL mechanisms: `FULLTEXT(name, definition)` on `concepts`, `INDEX(alias)` on `concept_aliases`, and `WHERE LIKE` + `EXISTS` + `LIMIT/OFFSET`.*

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
*SQL mechanisms: Composite `PK(parent_concept_id, child_concept_id)` (fast downward), reverse `INDEX(child_concept_id, parent_concept_id)` (fast upward), `CHECK (parent <> child)`, and atomic `ENUM` expansion locks.*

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
*SQL mechanisms: Composite FK `(parent_concept_id, child_concept_id)`, 3-column composite PK, `purpose_tags` lookup table (`ON DELETE RESTRICT`), and `v_concept_relations` (`LEFT JOIN`).*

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
*SQL mechanisms: `parameter_types` lookup table with `ENUM('LEARN', 'APPLY', 'METRIC')`, `INDEX(concept_id, parameter_type_id)`, and `v_concept_parameters`.*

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
*SQL mechanisms: Least-privilege `GRANT`s (`security.sql`), parameterized `JdbcClient` queries (anti-SQLi), and DB-level constraints.*

```mermaid
flowchart LR
    App["Spring Boot (JdbcClient)<br/>Parameterized :params + ORDER BY allowlist"]
    AppUser["MySQL: topic_tree_app<br/>GRANT SELECT, INSERT, UPDATE, DELETE<br/>(No DROP / ALTER / CREATE)"]
    ROUser["MySQL: topic_tree_readonly<br/>GRANT SELECT only"]
    DB["topic_tree (InnoDB)<br/>FKs + CHECK + UNIQUE + ENUM"]

    App --> AppUser --> DB
    ROUser --> DB
```
