USE concepts_explorer;

-- ============================================================
-- 1. CRUD EXAMPLES (INSERT, SELECT, UPDATE, DELETE)
-- ============================================================

-- CREATE: Insert a new concept stub under Databases (subject_id = 1)
INSERT INTO concepts (subject_id, slug, name)
VALUES (1, 'acid-transactions', 'ACID Transactions');

-- READ: Fetch a concept by its full_slug using v_concept_catalog
SELECT * FROM v_concept_catalog
WHERE full_slug = 'computer-science/databases/database';

-- UPDATE: Crystallize a model-specific definition in concept_definitions
INSERT INTO concept_definitions (concept_id, model_id, definition, purpose)
SELECT id, 1,
       'A set of properties guaranteeing reliable database transactions.',
       'Ensures data validity despite errors, power failures, or concurrent access.'
FROM concepts
WHERE subject_id = 1 AND slug = 'acid-transactions'
ON DUPLICATE KEY UPDATE definition = VALUES(definition), purpose = VALUES(purpose);

-- DELETE: Remove the test concept (cascades to concept_definitions)
DELETE FROM concepts
WHERE subject_id = 1 AND slug = 'acid-transactions';


-- ============================================================
-- 2. SEARCH (WHERE + LIKE + ALIASES), SORTING & PAGINATION
-- ============================================================

SELECT v.concept_id, v.full_slug, v.concept_name, v.subject_name, v.category_name
FROM v_concept_catalog AS v
WHERE v.concept_name LIKE '%Index%'
   OR EXISTS (
       SELECT 1 FROM concept_aliases AS ca
       WHERE ca.concept_id = v.concept_id AND ca.alias LIKE '%DB%'
   )
ORDER BY v.concept_name ASC
LIMIT 10 OFFSET 0;


-- ============================================================
-- 3. FOCAL-NODE ("HOURGLASS") DAG QUERIES (MULTI-TABLE JOINS)
-- ============================================================

-- Center node + model #1 definition + parameters
SELECT * FROM v_concept_catalog WHERE concept_id = 1;
SELECT * FROM concept_definitions WHERE concept_id = 1 AND model_id = 1;
SELECT * FROM v_concept_parameters WHERE concept_id = 1;

-- Above (Parents: what is concept #1 a part of?) — uses index_concept_components_child_parent_model
SELECT parent_concept_id, parent_name, model_name, purpose_tag_name, explanation
FROM v_concept_relations
WHERE child_concept_id = 1 AND model_id = 1
ORDER BY parent_name ASC;

-- Below (Children: what makes up concept #1?) — uses PRIMARY KEY
SELECT child_concept_id, child_name, model_name, purpose_tag_name, explanation
FROM v_concept_relations
WHERE parent_concept_id = 1 AND model_id = 1
ORDER BY child_name ASC;


-- ============================================================
-- 4. REPORTS (GROUP BY + AGGREGATE FUNCTIONS)
-- ============================================================

-- Report A: Number of concepts per category and subject
SELECT
    cat.name AS category_name,
    s.name AS subject_name,
    COUNT(c.id) AS concept_count
FROM categories AS cat
JOIN subjects AS s ON s.category_id = cat.id
LEFT JOIN concepts AS c ON c.subject_id = s.id
GROUP BY cat.id, cat.name, s.id, s.name
ORDER BY concept_count DESC, category_name ASC;

-- Report B: Most reused child concepts across the DAG (fan-in count)
SELECT
    c.id AS concept_id,
    c.name AS concept_name,
    COUNT(DISTINCT cc.parent_concept_id) AS parent_count
FROM concepts AS c
JOIN concept_components AS cc ON cc.child_concept_id = c.id
GROUP BY c.id, c.name
HAVING COUNT(DISTINCT cc.parent_concept_id) >= 2
ORDER BY parent_count DESC, c.name ASC
LIMIT 15;

-- Report C: Expansion status breakdown per AI model
SELECT
    m.model_name,
    cme.expansion_status,
    COUNT(*) AS concept_count
FROM concept_model_expansions AS cme
JOIN ai_models AS m ON m.id = cme.model_id
GROUP BY m.model_name, cme.expansion_status
ORDER BY m.model_name ASC, concept_count DESC;


-- ============================================================
-- 5. RECURSIVE DAG TRAVERSAL (WITH RECURSIVE CTE)
-- ============================================================

-- Full downward subtree from concept #1 for model #1 (depth-bounded against cycles)
WITH RECURSIVE concept_subtree AS (
    SELECT
        c.id AS concept_id,
        c.name AS concept_name,
        CAST(NULL AS UNSIGNED) AS parent_concept_id,
        0 AS depth
    FROM concepts AS c
    WHERE c.id = 1

    UNION ALL

    SELECT
        ch.id AS concept_id,
        ch.name AS concept_name,
        cc.parent_concept_id,
        cs.depth + 1 AS depth
    FROM concept_subtree AS cs
    JOIN concept_components AS cc ON cc.parent_concept_id = cs.concept_id AND cc.model_id = 1
    JOIN concepts AS ch ON ch.id = cc.child_concept_id
    WHERE cs.depth < 4
)
SELECT DISTINCT concept_id, concept_name, parent_concept_id, depth
FROM concept_subtree
ORDER BY depth ASC, concept_name ASC;
