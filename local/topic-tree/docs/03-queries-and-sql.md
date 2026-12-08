# 03 — Queries, Views & Reporting

*Living document — updated as `queries.sql` and `VIEW`s are implemented.*

## Planned SQL Coverage (Course Steps #5–#10)
- **Step 5 (Test Data)**: Expand [seed.sql](../seed.sql) with realistic multi-category, multi-level DAG data.
- **Step 6 (CRUD)**: `INSERT`, `SELECT`, `UPDATE`, and `DELETE` examples for concepts, components, parameters, and relation purposes.
- **Step 7 (Search, Sort & Pagination)**: `WHERE` + `LIKE` (plus `FULLTEXT`) with `ORDER BY` and `LIMIT ... OFFSET ...`.
- **Step 8 (Multi-Table `JOIN`s)**: Combine `categories`, `subjects`, `concepts`, `concept_components`, `relation_purposes`, and `purpose_tags`.
- **Step 9 (`GROUP BY` Reports)**:
  - Concept count per category/subject (`COUNT`, `GROUP BY`).
  - Most-reused child concepts across the DAG (`COUNT`, `GROUP BY`, `HAVING`).
  - Most common `purpose_tags` across relationships.
- **Step 10 (`VIEW`s)**:
  - `v_concept_catalog` — flattened `concepts` + `subjects` + `categories`.
  - `v_concept_relations` — readable parent → child edges with optional `purpose_tags` and `explanation`.
- **Bonus (Graph Traversal)**: MySQL 8+ `WITH RECURSIVE` CTE to fetch a full concept subtree.
