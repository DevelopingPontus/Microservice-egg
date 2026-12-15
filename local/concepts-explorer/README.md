# Concepts Explorer

A Spring Boot 4 + MySQL 8.4 application that crystallizes factual LLM knowledge into a shared, 3NF **Concept DAG** (Directed Acyclic Graph). Users can search existing concepts and aliases before calling an AI model, traverse upward (*Part Of*) and downward (*Composed Of*) in a focal-node ("hourglass") UI, and crystallize definitions, relation explanations, and grouped properties (`LEARN | APPLY | METRIC`) on demand.

---

## Prerequisites

- **Docker** (for MySQL 8.4)
- **Java 25** & **Maven 3.9+**
- *(Optional)* An **OpenAI-compatible API key** (default: [Groq free tier](https://console.groq.com/keys); also works with Gemini, OpenAI, or local LM Studio) — only required if you want to generate new concepts/definitions with AI. You can browse and search the 92 seeded concepts without any API key.

---

## Quick Start

### 1. Start MySQL (auto-loads `schema.sql` & `seed.sql`)

```bash
cd local/concepts-explorer
docker compose up -d
```

*(To reset the database cleanly to the seeded state at any time: `docker compose down -v && docker compose up -d`.)*

### 2. *(Optional)* Set your AI API key

Skip this step if you only want to browse and search the seeded 92-concept DAG:

```bash
export AI_API_KEY="gsk_your_groq_api_key"
```

*(Optional overrides: `AI_BASE_URL`, `AI_MODEL`, `AI_REASONING_EFFORT`, `DB_PASSWORD` — see `.env.example`.)*

### 3. Run Spring Boot

```bash
mvn spring-boot:run
```

Open **<http://localhost:8080>** in your browser.

---

## Connecting DBeaver

- **Host**: `localhost` · **Port**: `3306` · **Database**: `concepts_explorer`
- **App user**: `concepts_explorer_app` / `app_dev_password`
- **Admin user**: `root` / `root_dev_password`

---

## Project Files

- `schema.sql` — 9-table 3NF MySQL schema, constraints, indexes, and 3 `VIEW`s
- `seed.sql` — 92-concept DAG seed dataset
- `queries.sql` — Runnable CRUD, `LIKE` search + pagination, `JOIN`, `GROUP BY`, and `WITH RECURSIVE` queries
- `security.sql` — Least-privilege MySQL user roles (`concepts_explorer_app`, `concepts_explorer_readonly`)
- `ER_DIAGRAM.md` — Mermaid ER diagram of all 9 tables
- `docs/` — Chronological design logs and presentation slide diagrams
