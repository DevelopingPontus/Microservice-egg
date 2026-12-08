# 01 — Application & Vision

## What We Are Building
**Topic Tree** crystallizes LLM knowledge into a structured, reusable relational database. Instead of repeatedly asking an LLM to explain or break down the same concepts, factual, context-free knowledge is decomposed once into a shared **Directed Acyclic Graph (DAG)** of concepts in MySQL.

Each concept captures:
- **What it is** (`definition`)
- **Why it exists** (`purpose`)
- **What concepts make it up** (`concept_components`)
- **Why a component contributes to its parent** (`relation_purposes` + `purpose_tags`, e.g., *Faster*, *Robust*, *Scalable*)
- **Extensible factual attributes** (`concept_parameters` + `parameter_types`, e.g., *Difficulty*, *Estimated Study Minutes*, *Key Tradeoff*)

## Tech Stack
- **Database**: MySQL 8+ (inspected with DBeaver)
- **Backend**: Java 26 + Spring Boot 4.x using `JdbcClient` (explicit, parameterized SQL)
- **LLM Strategy**: Level-isolated structured output—each call only receives a single concept, never personal context.

## Change Log
1. **Defined core architecture**: Separated shared factual knowledge (concept DAG) from any personal context, using level-isolated LLM prompts so each expansion stays small and factual.
2. **Shifted from procedural steps to compositional concepts**: Focused nodes on *"what makes up X"* rather than *"how to do X"*, making concepts universal and reusable across the graph.
3. **Scoped v1 to the public concept DAG**: Deferred user-specific tables (`users`, `user_contexts`, `user_mastery`) to build and validate the core knowledge graph first.
