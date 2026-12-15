# Concepts Explorer — ER Diagram

This diagram reflects all 9 tables defined in [schema.sql](./schema.sql).

> **Viewing in VS Code:** Install the **Markdown Preview Mermaid Support** extension (`bierner.markdown-mermaid`), then open this file and press `Cmd+Shift+V` (macOS) to preview.

```mermaid
erDiagram
    categories {
        INT id PK
        VARCHAR slug UK
        VARCHAR name
    }

    subjects {
        INT id PK
        INT category_id FK
        VARCHAR slug UK
        VARCHAR name
    }

    concepts {
        INT id PK
        INT subject_id FK
        VARCHAR slug UK
        VARCHAR name
        TEXT definition
        TEXT purpose
        ENUM expansion_status
        ENUM parent_expansion_status
        TIMESTAMP created_at
    }

    concept_components {
        INT parent_concept_id PK,FK
        INT child_concept_id PK,FK
    }

    purpose_tags {
        INT id PK
        VARCHAR slug UK
        VARCHAR name
    }

    relation_purposes {
        INT parent_concept_id PK,FK
        INT child_concept_id PK,FK
        INT purpose_tag_id PK,FK
        TEXT explanation
    }

    parameter_types {
        INT id PK
        VARCHAR slug UK
        VARCHAR name
        ENUM parameter_group
        VARCHAR description
    }

    concept_parameters {
        INT id PK
        INT concept_id FK
        INT parameter_type_id FK
        TEXT value
        TIMESTAMP created_at
    }

    concept_aliases {
        INT id PK
        INT concept_id FK
        VARCHAR alias
    }

    categories ||--o{ subjects : "contains"
    subjects ||--o{ concepts : "groups"
    concepts ||--o{ concept_components : "parent_of"
    concepts ||--o{ concept_components : "child_of"
    concept_components ||--o{ relation_purposes : "explained_by"
    purpose_tags ||--o{ relation_purposes : "categorizes"
    concepts ||--o{ concept_parameters : "has"
    parameter_types ||--o{ concept_parameters : "defines"
    concepts ||--o{ concept_aliases : "known_as"
```
