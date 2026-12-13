-- Test-only queries (on the :test classpath, never in the app).

-- :name create-fixture-table! :!
-- :doc Makes a hand-made SQLite file with one table and no Ragtime migrations.
CREATE TABLE fixture (id INTEGER PRIMARY KEY, note TEXT NOT NULL);

-- :name insert-fixture-row! :!
-- :doc Adds a row so the file has real content.
INSERT INTO fixture (note) VALUES (:note);

-- :name column-names :? :*
-- :doc The column names of table :table (for migration tests).
SELECT name FROM pragma_table_info(:table) ORDER BY cid;
