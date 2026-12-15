USE concepts_explorer;

-- ============================================================
-- 1. CRUD EXAMPLES (INSERT, SELECT, UPDATE, DELETE)
-- ============================================================

-- CREATE: Insert a new concept stub under Databases (subject_id = 1)
INSERT INTO concepts (subject_id, slug, name, expansion_status)
VALUES (1, 'acid-transactions', 'ACID Transactions', 'UNEXPANDED');

-- READ: Fetch a concept by its full_slug using v_concept_catalog
SELECT * FROM v_concept_catalog
WHERE full_slug = 'computer-science/databases/index';

-- UPDATE: Crystallize definition, purpose, and status after LLM expansion
UPDATE concepts
SET definition = 'A set of properties guaranteeing reliable database transactions.',
    purpose = 'Ensures data validity despite errors, power failures, or concurrent access.',
    expansion_status = 'EXPANDED'
WHERE subject_id = 1 AND slug = 'acid-transactions';

-- DELETE: Remove the test concept
DELETE FROM concepts
WHERE subject_id = 1 AND slug = 'acid-transactions';


-- ============================================================
-- 2. SEARCH (WHERE + LIKE), SORTING & PAGINATION
-- ============================================================

-- Search concepts by keyword with sorting and pagination (page 1, 5 per page)
SELECT concept_id, full_slug, concept_name, subject_name, category_name, expansion_status
FROM v_concept_catalog
WHERE concept_name LIKE '%Index%'
   OR definition LIKE '%table%'
ORDER BY concept_name ASC
LIMIT 5 OFFSET 0;


-- ============================================================
-- 3. FOCAL-NODE ("HOURGLASS") DAG QUERIES (MULTI-TABLE JOINS)
-- ============================================================

-- Center node: Index (id = 2)
SELECT * FROM v_concept_catalog WHERE concept_id = 2;
SELECT * FROM v_concept_parameters WHERE concept_id = 2;

-- Above (Parents: what is "Index" a part of?) — uses index_concept_components_child_parent
SELECT parent_concept_id, parent_name, purpose_tag_name, explanation
FROM v_concept_relations
WHERE child_concept_id = 2
ORDER BY parent_name;

-- Below (Children: what makes up "Index"?) — uses PRIMARY KEY
SELECT child_concept_id, child_name, purpose_tag_name, explanation
FROM v_concept_relations
WHERE parent_concept_id = 2
ORDER BY child_name;


-- ============================================================
-- 4. REPORTS (GROUP BY + AGGREGATE FUNCTIONS)
-- ============================================================

-- Report A: Number of concepts per category and subject
SELECT
    cat.name AS category_name,
    s.name AS subject_name,
    COUNT(c.id) AS concept_count
FROM categories cat
JOIN subjects s ON s.category_id = cat.id
LEFT JOIN concepts c ON c.subject_id = s.id
GROUP BY cat.id, cat.name, s.id, s.name
ORDER BY concept_count DESC, category_name ASC;

-- Report B: Most reused child concepts across the DAG (fan-in count)
SELECT
    c.id AS concept_id,
    c.name AS concept_name,
    COUNT(cc.parent_concept_id) AS parent_count
FROM concepts c
JOIN concept_components cc ON cc.child_concept_id = c.id
GROUP BY c.id, c.name
HAVING COUNT(cc.parent_concept_id) >= 1
ORDER BY parent_count DESC, c.name ASC;

-- Report C: Most common purpose tags used across relationships
SELECT
    pt.name AS purpose_tag,
    COUNT(rp.purpose_tag_id) AS usage_count
FROM purpose_tags pt
LEFT JOIN relation_purposes rp ON rp.purpose_tag_id = pt.id
GROUP BY pt.id, pt.name
ORDER BY usage_count DESC, pt.name ASC;


-- ============================================================
-- 5. RECURSIVE DAG TRAVERSAL (WITH RECURSIVE CTE)
-- ============================================================

-- Full downward subtree from "Relational Database" (id = 1)
WITH RECURSIVE concept_subtree AS (
    SELECT
        c.id AS concept_id,
        c.name AS concept_name,
        CAST(NULL AS UNSIGNED) AS parent_concept_id,
        0 AS depth
    FROM concepts c
    WHERE c.id = 1

    UNION ALL

    SELECT
        ch.id AS concept_id,
        ch.name AS concept_name,
        cc.parent_concept_id,
        cs.depth + 1 AS depth
    FROM concept_subtree cs
    JOIN concept_components cc ON cc.parent_concept_id = cs.concept_id
    JOIN concepts ch ON ch.id = cc.child_concept_id
    WHERE cs.depth < 5
)
SELECT DISTINCT concept_id, concept_name, parent_concept_id, depth
FROM concept_subtree
ORDER BY depth ASC, concept_name ASC;
