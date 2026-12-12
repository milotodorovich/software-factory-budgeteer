-- :name ping :? :1
-- :doc Cheapest possible round trip to the database, used by GET /api/health.
SELECT 1 AS ok;

-- :name migration-count :? :1
-- :doc Number of Ragtime migrations applied to this database.
SELECT COUNT(*) AS n FROM ragtime_migrations;

-- :name table-exists :? :1
-- :doc 1 if a table with the given :name exists, else 0.
SELECT COUNT(*) AS n FROM sqlite_master WHERE type = 'table' AND name = :name;
