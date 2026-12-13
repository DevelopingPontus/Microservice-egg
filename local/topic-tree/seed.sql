USE topic_tree;

-- 1. Categories
INSERT INTO categories (slug, name) VALUES
    ('computer-science', 'Computer Science'),
    ('mathematics', 'Mathematics'),
    ('finance', 'Finance');

-- 2. Subjects
INSERT INTO subjects (category_id, slug, name) VALUES
    (1, 'databases', 'Databases'),
    (1, 'data-structures', 'Data Structures'),
    (1, 'networking', 'Networking'),
    (2, 'discrete-math', 'Discrete Mathematics'),
    (3, 'investing', 'Investing');

-- 3. Parameter Types (Predefined UI buttons)
INSERT INTO parameter_types (slug, name, description) VALUES
    ('difficulty', 'Difficulty', 'Relative learning difficulty (Beginner, Intermediate, Advanced)'),
    ('estimated-study-minutes', 'Estimated Study Minutes', 'Approximate time in minutes to grasp the concept'),
    ('key-tradeoff', 'Key Tradeoff', 'Main practical tradeoff or limitation of this concept'),
    ('common-pitfall', 'Common Pitfall', 'Frequent mistake learners or practitioners make');

-- 4. Purpose Tags (Why a component contributes to a parent concept)
INSERT INTO purpose_tags (slug, name) VALUES
    ('faster', 'Faster'),
    ('robust', 'Robust'),
    ('scalable', 'Scalable'),
    ('accurate', 'Accurate'),
    ('organized', 'Organized');

-- 5. Concepts (Clean, non-redundant slugs scoped by subject_id)
INSERT INTO concepts (subject_id, slug, name, definition, purpose, expansion_status) VALUES
    -- Databases (subject_id = 1)
    (1, 'relational-database', 'Relational Database',
        'A database structured to recognize relations among stored items of information using tables.',
        'Enforces data integrity and enables flexible querying with SQL.',
        'EXPANDED'),
    (1, 'index', 'Index',
        'A data structure that speeds up data retrieval operations on a database table.',
        'Avoids full table scans so queries remain fast as table size grows.',
        'EXPANDED'),
    (1, 'index-key', 'Index Key',
        'The column or set of columns whose values are stored in an index.',
        'Determines how rows are ordered and searched within the index.',
        'LEAF'),
    (1, 'row-pointer', 'Row Pointer',
        'A reference from an index entry to the physical or primary-key location of a table row.',
        'Allows the database engine to fetch the full row once a matching key is found.',
        'LEAF'),
    (1, 'normalization', 'Normalization',
        'The process of organizing tables and columns to minimize data redundancy.',
        'Prevents insert, update, and delete anomalies.',
        'EXPANDED'),
    (1, 'foreign-key', 'Foreign Key',
        'A column or group of columns that references a primary key in another table.',
        'Enforces referential integrity between related tables.',
        'LEAF'),
    (1, 'query-optimizer', 'Query Optimizer',
        'A database component that determines the most efficient way to execute a SQL query.',
        'Minimizes disk I/O and CPU time by choosing optimal join orders and indexes.',
        'EXPANDED'),

    -- Data Structures (subject_id = 2)
    (2, 'b-tree', 'B-Tree',
        'A self-balancing tree data structure that maintains sorted data for logarithmic-time lookups.',
        'Enables fast range queries and equality lookups on disk-backed storage.',
        'EXPANDED'),
    (2, 'tree-node', 'Tree Node',
        'A fundamental unit of a tree data structure containing keys and child pointers.',
        'Stores data and links to lower levels of the hierarchy.',
        'LEAF'),

    -- Networking (subject_id = 3)
    (3, 'http', 'HTTP',
        'An application-layer protocol for transmitting hypermedia documents such as HTML and JSON.',
        'Provides a standardized stateless request-response model for the web.',
        'UNEXPANDED'),

    -- Finance / Investing (subject_id = 5) — demonstrates homonym "index" in a different subject!
    (5, 'index', 'Index',
        'A statistical measure that tracks the performance of a basket of financial assets.',
        'Provides a benchmark for measuring market or sector performance.',
        'UNEXPANDED');

-- 6. Concept Components (Multi-level DAG with shared nodes)
-- IDs: 1=Relational Database, 2=Index, 3=Index Key, 4=Row Pointer, 5=Normalization,
--      6=Foreign Key, 7=Query Optimizer, 8=B-Tree, 9=Tree Node
INSERT INTO concept_components (parent_concept_id, child_concept_id) VALUES
    -- Relational Database -> Index, Normalization, Query Optimizer
    (1, 2),
    (1, 5),
    (1, 7),
    -- Index -> B-Tree, Index Key, Row Pointer
    (2, 8),
    (2, 3),
    (2, 4),
    -- Normalization -> Foreign Key
    (5, 6),
    -- Query Optimizer -> Index (shared child! Index has 2 parents: Relational Database & Query Optimizer)
    (7, 2),
    -- B-Tree -> Tree Node
    (8, 9);

-- 7. Relation Purposes (Optional tagged explanations on edges)
INSERT INTO relation_purposes (parent_concept_id, child_concept_id, purpose_tag_id, explanation) VALUES
    (1, 2, 1, 'Accelerates SELECT queries without scanning entire tables.'),
    (1, 5, 2, 'Prevents duplicate data and update anomalies across tables.'),
    (1, 5, 5, 'Separates entities cleanly into focused tables.'),
    (2, 8, 1, 'Enables O(log n) lookups instead of linear scans.'),
    (2, 8, 3, 'Stays balanced automatically as millions of rows are inserted.'),
    (2, 4, 1, 'Allows direct lookup of the physical row once a key matches.'),
    (7, 2, 1, 'Lets the optimizer pick index scans over full table scans.');

-- 8. Concept Parameters (Crystallized factual attributes)
INSERT INTO concept_parameters (concept_id, parameter_type_id, value) VALUES
    (1, 1, 'Beginner'),
    (2, 1, 'Intermediate'),
    (2, 2, '30'),
    (2, 3, 'Speeds up reads at the cost of slower writes and extra disk space.'),
    (2, 4, 'Indexing low-cardinality columns or forgetting composite index column order.'),
    (5, 1, 'Intermediate'),
    (5, 2, '45'),
    (8, 1, 'Advanced'),
    (8, 2, '60');

-- 9. Concept Aliases (Common abbreviations & alternate names for instant search)
INSERT INTO concept_aliases (concept_id, alias) VALUES
    (1, 'DB'),
    (1, 'RDBMS'),
    (2, 'DB Index'),
    (6, 'FK'),
    (8, 'Balanced Tree');
