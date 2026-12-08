# Topic Tree — ER Diagram

This diagram reflects all 11 tables defined in [schema.sql](./schema.sql).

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
        TIMESTAMP created_at
    }

    concept_components {
        INT parent_concept_id PK,FK
        INT child_concept_id PK,FK
        INT sort_order
    }

    parameter_types {
        INT id PK
        VARCHAR slug UK
        VARCHAR name
        VARCHAR description
    }

    concept_parameters {
        INT id PK
        INT concept_id FK
        INT parameter_type_id FK
        TEXT value
        TIMESTAMP created_at
    }

    users {
        INT id PK
        VARCHAR username UK
        ENUM plan
        TIMESTAMP created_at
    }

    user_contexts {
        INT id PK
        INT user_id FK
        VARCHAR title
        TEXT objective
        VARCHAR private_who
        VARCHAR private_where
        DATETIME due_date
        VARCHAR private_when_note
        TEXT private_notes
        ENUM status
        TIMESTAMP created_at
    }

    user_context_concepts {
        INT user_context_id PK,FK
        INT concept_id PK,FK
        ENUM added_by
        TIMESTAMP created_at
    }

    user_mastery {
        INT user_id PK,FK
        INT concept_id PK,FK
        TIMESTAMP mastered_at
    }

    concept_requests {
        INT id PK
        INT user_id FK
        VARCHAR requested_term
        ENUM outcome
        INT resolved_concept_id FK
        TIMESTAMP created_at
    }

    %% Public Layer
    categories ||--o{ subjects : "contains"
    subjects ||--o{ concepts : "groups"
    concepts ||--o{ concept_components : "parent_of"
    concepts ||--o{ concept_components : "child_of"
    concepts ||--o{ concept_parameters : "has"
    parameter_types ||--o{ concept_parameters : "defines"

    %% Private Layer
    users ||--o{ user_contexts : "owns"
    user_contexts ||--o{ user_context_concepts : "hooks_into"
    concepts ||--o{ user_context_concepts : "linked_in"
    users ||--o{ user_mastery : "masters"
    concepts ||--o{ user_mastery : "mastered_by"

    %% Control / Audit Layer
    users ||--o{ concept_requests : "submits"
    concepts |o--o{ concept_requests : "resolves_to"
```
