# 01 — Application & Vision

## Overview
**Topic Tree** is a system for **crystallizing LLM knowledge into a structured, reusable relational database**. Instead of repeatedly asking an LLM to explain or break down the same concepts, factual, context-free knowledge is decomposed once into a shared **Directed Acyclic Graph (DAG)** of concepts and stored in MySQL.

Each concept captures:
- **What it is** (`definition`)
- **Why it exists** (`purpose`)
- **What concepts make it up** (`concept_components`)
- **Why a component contributes to its parent** (`relation_purposes` + `purpose_tags`, e.g., *Faster*, *Robust*, *Scalable*)
- **Extensible factual attributes** (`concept_parameters` + `parameter_types`, e.g., *Difficulty*, *Estimated Study Minutes*, *Key Tradeoff*)

## Information Handled
- **Taxonomy**: `categories` (broad domains like *Computer Science*) → `subjects` (sub-domains like *Databases*) → `concepts` (e.g., *Database Index*).
- **Compositional Graph (DAG)**: Parent-to-child relationships between concepts (`concept_components`), plus optional tagged explanations (`relation_purposes`, `purpose_tags`).
- **Crystallized Metadata**: Typed key-value parameters (`concept_parameters`, `parameter_types`).

## Tech Stack
- **Database**: MySQL 8+ (managed & inspected with DBeaver)
- **Backend**: Java 26 + Spring Boot 4.x using **`JdbcClient`** (explicit, parameterized SQL)
- **LLM Strategy**: Level-isolated structured output (each call only receives a single concept, never personal context)

## Course Checklist Progress
- [x] 1. Describe the application and data handled *(this document)*
- [x] 2. Draw an ER/EER diagram ([ER_DIAGRAM.md](../ER_DIAGRAM.md))
- [x] 3. Create tables with appropriate types, PKs, and FKs ([schema.sql](../schema.sql))
- [x] 4. Show at least one 1:N and one M:N relation
- [x] 5. Generate and import realistic test data ([seed.sql](../seed.sql) — initial)
- [ ] 6. CRUD SQL queries (`INSERT`, `SELECT`, `UPDATE`, `DELETE`)
- [ ] 7. Search with `WHERE` / `LIKE`, sorting, and pagination
- [ ] 8. `JOIN`s combining multiple tables
- [ ] 9. Report with `GROUP BY` and aggregate function
- [ ] 10. At least one `VIEW`
- [ ] 11. Connect from Java and run explicit SQL queries
- [ ] 12. Use parameterized queries for user input
- [ ] 13. Describe security (permissions, SQL injection, referential integrity)
- [x] 14. Document and motivate key design choices ([02-database-design.md](./02-database-design.md))
