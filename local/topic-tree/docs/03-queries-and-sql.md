# 03 — Queries, Views & Reporting

See [schema.sql](../schema.sql) (views), [seed.sql](../seed.sql) (test data), and [queries.sql](../queries.sql) (SQL queries).

## Change Log (What & Why)

1. **Added 3 `VIEW`s to `schema.sql`**
   - **What**: Created `v_concept_catalog` (computing `full_slug` via `CONCAT_WS('/', cat.slug, s.slug, c.slug)`), `v_concept_relations` (bidirectional DAG edges with optional `relation_purposes` and `purpose_tags`), and `v_concept_parameters`.
   - **Why**: Aligns directly with the focal-node UI read patterns (center concept, parents above, children below, and crystallized parameters) without duplicating data or repeating joins.

2. **Expanded `seed.sql` with realistic multi-level DAG data**
   - **What**: Added 3 categories, 5 subjects, 11 concepts (including homonym `index` in both `databases` and `investing`), multi-level edges with shared child nodes (`Index` under both `Relational Database` and `Query Optimizer`), `relation_purposes`, and `concept_parameters`.
   - **Why**: Verifies `UNIQUE(subject_id, slug)`, composite FKs, homonym separation, and bidirectional traversal in DBeaver before writing Java code.

3. **Created `queries.sql`**
   - **What**: Added runnable SQL for CRUD (`INSERT`, `SELECT`, `UPDATE`, `DELETE`), `WHERE`/`LIKE` search with sorting and pagination (`LIMIT`/`OFFSET`), focal-node upward/downward `JOIN` queries, `GROUP BY` aggregate reports, and a `WITH RECURSIVE` downward subtree query.
   - **Why**: Validates every query shape directly in MySQL/DBeaver before embedding them as parameterized queries in Spring Boot `JdbcClient`.
