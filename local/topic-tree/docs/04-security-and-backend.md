# 04 — Backend Integration & Security

*Living document — updated as the Java 26 + Spring Boot 4.x backend and MySQL security scripts are implemented.*

## Backend Architecture (Course Steps #11–#12)
- **Runtime**: Java 26 + Spring Boot 4.x
- **Data Access**: Spring **`JdbcClient`** with explicit SQL queries and named parameter bindings (`:param`), avoiding hidden ORM SQL.

## Security Aspects (Course Step #13)
- **Least-Privilege Permissions**: Dedicated MySQL application user with `GRANT SELECT, INSERT, UPDATE, DELETE` on `topic_tree.*` only (no `DROP`, `ALTER`, or `SUPER` privileges).
- **SQL Injection Prevention**: Strict use of parameterized queries (`JdbcClient` bound parameters) for all user-supplied input—never string concatenation.
- **Referential Integrity**:
  - `FOREIGN KEY` constraints across all relationships.
  - `ON DELETE RESTRICT` on lookup/parent tables (`categories`, `subjects`, `parameter_types`, `purpose_tags`) to prevent orphaned or silently wiped data.
  - `ON DELETE CASCADE` on dependent junction/attribute rows (`concept_components`, `relation_purposes`, `concept_parameters`).
  - `CHECK` constraints (`chk_no_self_loop`, lowercase kebab-case `REGEXP_LIKE` on `slug`).
