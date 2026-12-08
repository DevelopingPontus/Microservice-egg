USE topic_tree;

-- Seed Categories
INSERT INTO categories (slug, name) VALUES
    ('computer-science', 'Computer Science'),
    ('mathematics', 'Mathematics'),
    ('biology', 'Biology');

-- Seed Subjects
INSERT INTO subjects (category_id, slug, name) VALUES
    (1, 'databases', 'Databases'),
    (1, 'networking', 'Networking'),
    (2, 'discrete-math', 'Discrete Mathematics');

-- Seed Parameter Types (Predefined UI buttons)
INSERT INTO parameter_types (slug, name, description) VALUES
    ('difficulty', 'Difficulty', 'Relative learning difficulty (e.g., Beginner, Intermediate, Advanced)'),
    ('estimated-study-minutes', 'Estimated Study Minutes', 'Approximate time in minutes to grasp the concept'),
    ('key-tradeoff', 'Key Tradeoff', 'Main practical tradeoff or limitation of this concept'),
    ('common-pitfall', 'Common Pitfall', 'Frequent mistake learners or practitioners make');

-- Seed Concepts (Databases)
INSERT INTO concepts (subject_id, slug, name, definition, purpose, expansion_status) VALUES
    (1, 'database-index', 'Database Index',
        'A data structure that speeds up data retrieval operations on a database table.',
        'Avoids full table scans so queries remain fast as table size grows.',
        'EXPANDED'),
    (1, 'b-tree', 'B-Tree',
        'A self-balancing tree data structure that maintains sorted data for logarithmic-time lookups.',
        'Enables fast range queries and equality lookups on disk-backed storage.',
        'UNEXPANDED'),
    (1, 'index-key', 'Index Key',
        'The column or set of columns whose values are stored in an index.',
        'Determines how rows are ordered and searched within the index.',
        'UNEXPANDED'),
    (1, 'row-pointer', 'Row Pointer',
        'A reference from an index entry to the physical or primary-key location of a table row.',
        'Allows the database engine to fetch the full row once a matching key is found.',
        'UNEXPANDED');

-- Link Concept Components (Database Index -> B-Tree, Index Key, Row Pointer)
INSERT INTO concept_components (parent_concept_id, child_concept_id) VALUES
    (1, 2),
    (1, 3),
    (1, 4);

-- Seed Purpose Tags
INSERT INTO purpose_tags (slug, name) VALUES
    ('faster', 'Faster'),
    ('robust', 'Robust'),
    ('scalable', 'Scalable'),
    ('accurate', 'Accurate');

-- Seed Relation Purposes (Optional explanations on specific edges)
INSERT INTO relation_purposes (parent_concept_id, child_concept_id, purpose_tag_id, explanation) VALUES
    (1, 2, 1, 'Enables O(log n) lookups instead of full table scans.'),
    (1, 2, 3, 'Stays balanced automatically as millions of rows are inserted.'),
    (1, 4, 1, 'Allows direct lookup of the physical row once a key matches.');

-- Seed Concept Parameters
INSERT INTO concept_parameters (concept_id, parameter_type_id, value) VALUES
    (1, 1, 'Intermediate'),
    (1, 2, '30'),
    (1, 3, 'Speeds up SELECT queries at the cost of slower INSERT/UPDATE/DELETE and extra disk space.');
