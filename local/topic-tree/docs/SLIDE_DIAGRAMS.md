# Presentation Slide Diagrams

Focused, slide-ready Mermaid diagrams — one per feature, showing **only** the relevant tables and steps to pair alongside a live UI GIF.

---

## Slide 1 — Search-Before-LLM & Concept Resolution
*Pair with GIF: typing `"DB"` (instant hit via alias) → typing `"Batman"` (rejected with reason) → typing `"Index"` (resolved & added).*

```mermaid
sequenceDiagram
    actor User
    participant UI
    participant MySQL as MySQL (v_concept_catalog + concept_aliases)
    participant AI as AI Gatekeeper

    User->>UI: Type query
    UI->>MySQL: GET /api/concepts/search (LIKE + aliases)
    MySQL-->>UI: Instant suggestions (0 AI calls)

    alt User clicks suggestion
        UI-->>User: Load concept immediately
    else Not listed -> Click "Ask AI to resolve"
        UI->>MySQL: FULLTEXT top 10 candidates + categories/subjects
        UI->>AI: Resolve query (strict JSON Schema)
        alt Invalid (e.g. "Batman")
            AI-->>UI: isValidQuery = false + rejectionReason
            UI-->>User: Clean toast explanation (422)
        else Valid
            AI-->>MySQL: Reuse matchedConceptId OR insert UNEXPANDED stub
            MySQL-->>UI: Focus resolved concept(s)
        end
    end
```

---

## Slide 2 — Focal-Node ("Hourglass") DAG Traversal
*Pair with GIF: clicking a parent above or child below to re-center the DAG.*

```mermaid
flowchart TD
    P1["Parent: Relational Database"]
    P2["Parent: Query Optimizer"]
    C["CENTER: Index<br/>(computer-science/databases/index)"]
    CH1["Child: B-Tree"]
    CH2["Child: Index Key"]
    CH3["Child: Row Pointer"]

    P1 -->|"index_concept_components_child_parent"| C
    P2 -->|"Upward lookup (fast)"| C
    C -->|"PRIMARY KEY (parent, child)"| CH1
    C -->|"Downward lookup (fast)"| CH2
    C --> CH3
```

---

## Slide 3 — Independent Downward & Upward Expansion
*Pair with GIF: clicking `↓ Expand Components` and `↑ Expand Parents` on a concept.*

```mermaid
sequenceDiagram
    actor User
    participant API as Spring Boot
    participant MySQL as MySQL (concepts + concept_components)
    participant AI

    User->>API: POST /expand (down) OR /expand-up (up)
    API->>MySQL: Atomic lock: SET status = 'EXPANDING' WHERE status = 'UNEXPANDED'
    alt Already EXPANDED / LEAF / ROOT
        MySQL-->>API: 0 rows updated (skip AI!)
        API-->>User: Return cached DAG
    else Lock acquired (1 row)
        API->>AI: Expand single concept (name, category, subject)
        AI-->>API: Structured list of concepts (or isLeaf / isRoot)
        API->>MySQL: findOrCreate stubs + INSERT IGNORE edges + SET EXPANDED
        MySQL-->>User: Updated hourglass view
    end
```

---

## Slide 4 — On-Demand Define & Alias Crystallization
*Pair with GIF: clicking `Define Concept (AI)` → What/Why appear + aliases saved for instant future search.*

```mermaid
flowchart LR
    Btn["Click: Define Concept"] --> AI["AI (Single Call)<br/>What + Why + Aliases"]
    AI --> C["concepts<br/>(definition, purpose)"]
    AI --> A["concept_aliases<br/>(e.g. DB, RDBMS, FK)"]
    A -->|"0 AI calls next time"| Search["Live Search Bar"]
```

---

## Slide 5 — Optional Relation Explanations
*Pair with GIF: clicking `Explain relation` on a child card → purple tag + 1-sentence explanation appear.*

```mermaid
erDiagram
    concepts {
        INT id PK
        VARCHAR name
    }
    concept_components {
        INT parent_concept_id PK,FK
        INT child_concept_id PK,FK
    }
    relation_purposes {
        INT parent_concept_id PK,FK
        INT child_concept_id PK,FK
        INT purpose_tag_id PK,FK
        TEXT explanation
    }
    purpose_tags {
        INT id PK
        VARCHAR slug UK
        VARCHAR name
    }

    concepts ||--o{ concept_components : "parent / child"
    concept_components ||--o{ relation_purposes : "optional"
    purpose_tags ||--o{ relation_purposes : "tags (grows organically)"
```

---

## Slide 6 — Grouped Properties (`LEARN | APPLY | METRIC`)
*Pair with GIF: expanding `▸ Crystallized Parameters` → clicking `+ Key Tradeoff` → value saved and displayed.*

```mermaid
flowchart LR
    Def["Concept Defined"] --> Sug["POST /parameters/suggest<br/>(AI classifies into 3 lenses)"]
    Sug --> L["LEARN<br/>Difficulty, Study Time"]
    Sug --> A["APPLY<br/>Key Tradeoff, Pitfall"]
    Sug --> M["METRIC<br/>Time Complexity, Formula"]
    L & A & M -->|"User clicks + button"| Save["POST /parameters/{slug}<br/>Saved in concept_parameters"]
```
