# Concepts Explorer — ER Diagram (Multi-Model DAG)

This diagram reflects all 12 tables defined in [schema.sql](../schema.sql).

```mermaid
erDiagram
    ai_models {
        INT id PK
        VARCHAR provider
        VARCHAR model_name
        TIMESTAMP created_at
    }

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
        TIMESTAMP created_at
    }

    concept_definitions {
        INT concept_id PK,FK
        INT model_id PK,FK
        TEXT definition
        TEXT purpose
        TIMESTAMP created_at
    }

    concept_model_expansions {
        INT concept_id PK,FK
        INT model_id PK,FK
        ENUM expansion_status
        ENUM parent_expansion_status
    }

    concept_components {
        INT parent_concept_id PK,FK
        INT child_concept_id PK,FK
        INT model_id PK,FK
    }

    purpose_tags {
        INT id PK
        VARCHAR slug UK
        VARCHAR name
    }

    relation_purposes {
        INT parent_concept_id PK,FK
        INT child_concept_id PK,FK
        INT model_id PK,FK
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
    concepts ||--o{ concept_definitions : "defined_by"
    ai_models ||--o{ concept_definitions : "authors"
    concepts ||--o{ concept_model_expansions : "tracked_per_model"
    ai_models ||--o{ concept_model_expansions : "expands"
    concepts ||--o{ concept_components : "parent_of"
    concepts ||--o{ concept_components : "child_of"
    ai_models ||--o{ concept_components : "generates_edge"
    concept_components ||--o{ relation_purposes : "explained_by"
    purpose_tags ||--o{ relation_purposes : "categorizes"
    concepts ||--o{ concept_parameters : "has"
    parameter_types ||--o{ concept_parameters : "defines"
    concepts ||--o{ concept_aliases : "known_as"
```
