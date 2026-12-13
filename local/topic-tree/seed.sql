USE topic_tree;

-- Minimal bootstrap lookup data only (all concepts, edges, aliases, and parameters
-- are generated organically via the app and can later be dumped back into seed.sql).

-- 1. Starter Parameter Types
INSERT INTO parameter_types (slug, name, description) VALUES
    ('difficulty', 'Difficulty', 'Relative learning difficulty (Beginner, Intermediate, Advanced)'),
    ('estimated-study-minutes', 'Estimated Study Minutes', 'Approximate time in minutes to grasp the concept'),
    ('key-tradeoff', 'Key Tradeoff', 'Main practical tradeoff or limitation of this concept'),
    ('common-pitfall', 'Common Pitfall', 'Frequent mistake learners or practitioners make');

-- 2. Starter Purpose Tags
INSERT INTO purpose_tags (slug, name) VALUES
    ('faster', 'Faster'),
    ('robust', 'Robust'),
    ('scalable', 'Scalable'),
    ('accurate', 'Accurate'),
    ('organized', 'Organized');
