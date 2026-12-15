-- ============================================================
-- Topic Tree — MySQL 8+ Security & Least-Privilege Users
-- Run this script as an admin (e.g., root) in DBeaver.
-- Replace placeholder passwords before running in any real environment.
-- ============================================================

-- 1. Application User (used by Spring Boot via environment variables)
--    Allowed: SELECT, INSERT, UPDATE, DELETE on topic_tree.*
--    Denied:  DROP, ALTER, CREATE, GRANT, or access to any other database
CREATE USER IF NOT EXISTS 'topic_tree_app'@'localhost'
    IDENTIFIED BY 'CHANGE_ME_APP_PASSWORD';

GRANT SELECT, INSERT, UPDATE, DELETE
    ON topic_tree.*
    TO 'topic_tree_app'@'localhost';

-- 2. Read-Only User (optional: for reporting, analytics, or safe browsing)
--    Allowed: SELECT only on topic_tree.*
CREATE USER IF NOT EXISTS 'topic_tree_readonly'@'localhost'
    IDENTIFIED BY 'CHANGE_ME_READONLY_PASSWORD';

GRANT SELECT
    ON topic_tree.*
    TO 'topic_tree_readonly'@'localhost';

-- Apply privilege changes immediately
FLUSH PRIVILEGES;

-- Verify granted privileges
SHOW GRANTS FOR 'topic_tree_app'@'localhost';
SHOW GRANTS FOR 'topic_tree_readonly'@'localhost';
