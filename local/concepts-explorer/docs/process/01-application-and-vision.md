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
4. **Documented future optional extensions**: Noted the pre-classification router (`CONCEPT | ACTION | OTHER`), a separate ordered Action DAG that bridges into concepts, and the rule that shared DAGs stay general (no overly specific instances like individual recipes).

## Future Optional Extensions

- **Input Router (`CONCEPT | ACTION | OTHER`)**: A lightweight classification step before creation/expansion so only true concepts enter the Concept DAG.
- **Action Dimension (`actions`, `action_steps`, `action_concepts`)**: A separate ordered DAG for procedural "how-to" workflows with self-contained verb phrases (e.g., *Prepare to Change Tires*) that hook into factual `concepts`.
- **General Patterns Only (No Specifics)**: Shared DAGs stay at the reusable pattern level (e.g., *Make Pasta Dish* rather than a separate DAG per recipe); instance-specific details are distributed as context onto relevant nodes rather than stored as new DAGs.
- **Private User Layer**: Re-introducing `users`, `user_contexts`, `user_context_concepts`, `user_mastery`, and `concept_requests` (with cooldowns) once the core public DAG is solid.
- **Deep Multi-Hop View with SCC Clustering**: When adding a 3+ level graph view, detect Strongly Connected Components (e.g., `Index ↔ Term`) and collapse them into co-defined clusters (Condensation DAG) to handle circular relations cleanly.
- **One-Click "Find All Roots / Leaves" Orchestrator**: A BFS orchestrator (`findAllRoots` / `findAllLeaves` with a `visited` set and `maxDepth` cap) that reuses `expandParents(id)` upward until `ROOT` or `expandConcept(id)` downward until `LEAF`, skipping already-expanded nodes automatically.
