# 04 — Backend & Security

See [security.sql](../security.sql) for MySQL user roles and privileges.

## Security Architecture (Defense in Depth)

1. **Least-Privilege DB Roles (`security.sql`)**:
   - `'topic_tree_app'@'localhost'` has only `SELECT, INSERT, UPDATE, DELETE` on `topic_tree.*` (no `DROP`, `ALTER`, `CREATE`, or cross-database access).
   - `'topic_tree_readonly'@'localhost'` has `SELECT` only for safe reporting/browsing.
   - Schema changes (`schema.sql`) are run by an admin account, never by the running application.
2. **SQL Injection Prevention**:
   - All user input is bound via parameterized queries (`JdbcClient` named parameters `:param`), never concatenated into SQL strings.
   - Dynamic `ORDER BY` columns use a strict Java allowlist.
3. **Referential Integrity & Structural Validation**:
   - Enforced at the MySQL boundary via `FOREIGN KEY` (`ON DELETE RESTRICT` / `CASCADE`, `ON UPDATE RESTRICT`), `CHECK` constraints (`REGEXP_LIKE` for lowercase slugs, `<>` for no self-loops), `UNIQUE`, `NOT NULL`, and `ENUM`.
4. **Semantic Filtering**:
   - MySQL validates *structure*; the Spring Boot + LLM gatekeeper validates *meaning* (e.g., rejecting nonsensical concept proposals before they reach the database).
5. **Credential Hygiene**:
   - Database passwords are supplied via environment variables (`.env` in `.gitignore`), never hardcoded or committed.

## Change Log (What & Why)

1. **Created `security.sql` (`09fb93e`)**
   - **What**: Added least-privilege MySQL users (`topic_tree_app` and `topic_tree_readonly`) with scoped `GRANT`s on `topic_tree.*`.
   - **Why**: Ensures the Spring Boot application never connects as `root`, limiting the blast radius of any bug or breach while keeping schema DDL under admin control.

2. **Scaffolded Java 26 + Spring Boot 4.0 Maven backend with `JdbcClient` (`a3eb305`)**
   - **What**: Added `pom.xml`, `.gitignore`, `.env.example`, `application.properties`, `ConceptModels`, `ConceptRepository` (explicit parameterized SQL), and `ConceptController` (search, focal-node view, CRUD, lookup tables, and `GROUP BY` reports).
   - **Why**: Establishes a clean SQL-first backend where every user input is parameterized via `JdbcClient`, `ORDER BY` uses a strict allowlist, and credentials/API keys are injected via environment variables (ready for Gemini's OpenAI-compatible endpoint).

3. **Added 3-stage Gemini structured-output service (`0e0bccf`)**
   - **What**: Added `GeminiClient` (OpenAI-compatible `json_schema` structured output with retry backoff), `AiDtos`, `ConceptAiService`, and 5 REST endpoints (`/resolve`, `/expand`, `/define`, `/relations/{childId}/explain`, `/parameters/{slug}`).
   - **Why**: Keeps each LLM call laser-focused on one atomic job (discover components by name/category/subject, define on demand, explain relations on demand, crystallize parameters on demand) and caches every result in MySQL so nothing is generated twice.

4. **Added focal-node ("hourglass") DAG UI (`5c96689`)**
   - **What**: Added `src/main/resources/static/index.html` served directly by Spring Boot with a live search-before-LLM bar, parents above, focused concept in the center (with Define, Expand, and predefined parameter buttons), and children below (with Explain relation buttons).
   - **Why**: Lets users traverse the DAG by clicking any parent or child to re-center, while keeping MySQL search ahead of any Gemini call.

5. **Added Docker Compose for MySQL 8.4 (`5459e2f`)**
   - **What**: Added `docker-compose.yml` running `mysql:8.4` with a persistent volume, healthcheck, and auto-initialization mounting `schema.sql` and `seed.sql` into `/docker-entrypoint-initdb.d/`.
   - **Why**: Gives a reproducible one-command local MySQL instance ready for DBeaver and Spring Boot.

6. **Dynamic `parameter_types` crystallization during Define**
   - **What**: Extended `defineConcept` to pass existing `parameter_types` slugs and save 1–4 relevant factual parameters (reusing existing types or creating new ones via `findOrCreateParameterType`).
   - **Why**: Lets domain-specific parameters (e.g., `time-complexity`, `formula`) grow organically like `purpose_tags` with zero extra LLM calls.

7. **Service-Layer Refactor, DRY `PromptTemplates`, and Plain-Name Slug Generation (`refactor/service-helpers`)**
   - **What**: Extracted atomic public helpers into `ConceptAiHelpers`, renamed `GeminiClient` → `AiClient`, centralized all 7 system prompts into `PromptTemplates` (standardized `Input -> Task -> Rules` with positive-only rules), and switched LLM outputs to plain Title Case names while Java computes all slugs deterministically via `toSlug()`.
   - **Why**: Keeps `ConceptAiService` as a thin orchestrator, eliminates duplicated/drifting prompt rules, removes kebab-case formatting errors, and makes every helper directly unit-testable (34 JUnit 5 tests passing).

8. **2-Step Expansion with Aliases & Batched Candidate Reconciliation**
   - **What**: `expandConcept` now passes grouped `Parent concepts (and their other children)` context and returns proposed children with `aliases`. Before inserting, `resolveDiscoveredConcepts` searches MySQL by name and alias, reuses exact matches at 0 tokens, and runs a single batched reconciliation LLM call returning `{ proposedIndex, matchedConceptId }` only when ambiguous candidates exist.
   - **Why**: Eliminates homonym word-sense drift and prevents duplicate concepts at write time without wasting extra calls on exact matches or brand-new concepts.

9. **Dual-Track Auto-Explorer (Free Groq + Paid Budgeted Mistral) & Per-Model DAG Isolation**
   - **What**: Separated `AutoExploreScheduler` into a free auto-running track (Groq, with 15-minute re-probing for rolling 24h limits and optional `@t=<val>` temperature DAG splits) and a faster paid Mistral track (`mistral-5-flash`, 5s interval / batch 20) gated by an explicit token budget (`POST /api/auto-explore/budget?tokens=N`) with live USD spend tracking. Scoped DFS-down (`ORDER BY c.id DESC`) → Expand-Peak-Up queues and existing category/subject lists strictly per model.
   - **Why**: Lets free tiers run continuously in the background while paid APIs never spend credits without an explicit budget, and prevents one model's taxonomy from biasing another.

10. **Scheduled Pure-SQL Audit & Safe Transactional Merge (`ConceptAuditService`)**
    - **What**: Added daily `@Scheduled` pure-SQL data-quality checks (`GET /api/admin/audit`) and a `@Transactional` `POST /api/admin/merge?keepId=X&dropId=Y` endpoint.
    - **Why**: Surfaces CamelCase, plural, or cross-subject anomalies at zero token cost and merges duplicates safely without wiping the database.

11. **Walkable 3D Graph with Category-Colored Links (`graph.html`)**
    - **What**: Updated `graph.html` to color links and directional arrows by the child concept's category (with pink highlights for mutual circular pairs, gold for `ROOT` peaks, emerald for `LEAF` origins) and fixed `clearFocus()` redraws.
    - **Why**: Makes cross-domain transitions (e.g., `Computer Science` → `Physics` → `Mathematics`) immediately visible in 3D.
