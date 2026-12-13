-- Read-only queries for the history (budgeteer.db.history). Nothing here writes.
-- budgeteer.domain.history builds the API shapes and reuses the month totals.

-- :name all-lines :? :*
-- :doc Every budget line of every month, with its budget_month_id. One query for
-- the whole summary (not one per month); callers group by budget_month_id.
SELECT * FROM budget_lines
ORDER BY budget_month_id, id;

-- :name all-income :? :*
-- :doc Every income entry of every month, with its budget_month_id.
SELECT * FROM income_entries
ORDER BY budget_month_id, id;

-- :name lines-by-bill :? :*
-- :doc Every line copied from bill :bill_id, with its budget month (YYYY-MM),
-- newest month first. One-off lines have no bill_id, so they never match.
SELECT l.*, m.month
FROM budget_lines l
JOIN budget_months m ON m.id = l.budget_month_id
WHERE l.bill_id = :bill_id
ORDER BY m.month DESC, l.id;
