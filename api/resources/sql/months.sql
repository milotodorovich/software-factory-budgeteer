-- Queries for budget months, their lines and income entries (budgeteer.db.months).
-- Booleans are stored as 0/1; budgeteer.domain.month maps rows to and from the
-- API shape and owns every rule (copying, prefill, totals, order).

-- :name list-months :? :*
-- :doc Every stored budget month (id, month), newest first. YYYY-MM sorts as text.
SELECT id, month FROM budget_months
ORDER BY month DESC;

-- :name get-month :? :1
-- :doc One budget month by :month (YYYY-MM), or nil.
SELECT id, month FROM budget_months WHERE month = :month;

-- :name insert-month! :<! :1
-- :doc Inserts budget month :month and returns the row. The UNIQUE constraint on
-- month refuses a duplicate.
INSERT INTO budget_months (month) VALUES (:month)
RETURNING id, month;

-- :name insert-line! :<! :1
-- :doc Inserts one line into budget month :budget_month_id and returns the row.
INSERT INTO budget_lines (budget_month_id, bill_id, name, amount_cents, due_day, half,
                          pay_link, counts_toward_leftover, status)
VALUES (:budget_month_id, :bill_id, :name, :amount_cents, :due_day, :half,
        :pay_link, :counts_toward_leftover, :status)
RETURNING *;

-- :name lines-by-month :? :*
-- :doc Every line of budget month :budget_month_id, with its source bill's kind
-- and remaining balance (bill_kind, bill_remaining_balance_cents; NULL for a
-- one-off line), from which budgeteer.domain.month/row->line builds the line's
-- installment figures. Callers sort with budgeteer.domain.month/sort-lines (the
-- order is a domain rule).
SELECT l.*, b.kind AS bill_kind, b.remaining_balance_cents AS bill_remaining_balance_cents
FROM budget_lines l
LEFT JOIN bills b ON b.id = l.bill_id
WHERE l.budget_month_id = :budget_month_id
ORDER BY l.id;

-- :name income-by-month :? :*
-- :doc Every income entry of budget month :budget_month_id, by id.
SELECT * FROM income_entries WHERE budget_month_id = :budget_month_id
ORDER BY id;

-- :name insert-income! :<! :1
-- :doc Inserts an income entry into budget month :budget_month_id and returns it.
INSERT INTO income_entries (budget_month_id, half, amount_cents, label)
VALUES (:budget_month_id, :half, :amount_cents, :label)
RETURNING *;

-- :name update-income! :<! :1
-- :doc Sets amount and label of entry :id in budget month :budget_month_id and
-- returns it, or nil if that month has no such entry. The half never changes.
UPDATE income_entries
SET amount_cents = :amount_cents,
    label = :label,
    updated_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
WHERE id = :id AND budget_month_id = :budget_month_id
RETURNING *;

-- :name delete-income! :! :n
-- :doc Deletes entry :id of budget month :budget_month_id; returns rows deleted (0 or 1).
DELETE FROM income_entries
WHERE id = :id AND budget_month_id = :budget_month_id;

-- :name update-line! :<! :1
-- :doc Sets the status and/or the amount of line :id in budget month
-- :budget_month_id and returns it, or nil if that month has no such line. A nil
-- :status or :amount_cents keeps the stored value (see
-- budgeteer.domain.month/line-patch->row). Only this month's line changes: the
-- source bill and other months are never touched here (an installment bill's
-- balance changes through update-bill-balance! in the same transaction).
UPDATE budget_lines
SET status = COALESCE(:status, status),
    amount_cents = COALESCE(:amount_cents, amount_cents),
    updated_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
WHERE id = :id AND budget_month_id = :budget_month_id
RETURNING *;

-- :name get-line :? :1
-- :doc Line :id of budget month :budget_month_id, or nil (also nil for a line of
-- another month). Handlers use it to tell an unknown line (404) from a copied
-- line that cannot change this way (409).
-- Carries the source bill's kind and balance like lines-by-month.
SELECT l.*, b.kind AS bill_kind, b.remaining_balance_cents AS bill_remaining_balance_cents
FROM budget_lines l
LEFT JOIN bills b ON b.id = l.bill_id
WHERE l.id = :id AND l.budget_month_id = :budget_month_id;

-- :name update-one-off! :<! :1
-- :doc Sets every editable field of one-off line :id (bill_id IS NULL) in budget
-- month :budget_month_id and returns it, or nil when that month has no such
-- one-off. Status and half never change here; a copied line is never touched.
UPDATE budget_lines
SET name = :name,
    amount_cents = :amount_cents,
    due_day = :due_day,
    pay_link = :pay_link,
    counts_toward_leftover = :counts_toward_leftover,
    updated_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
WHERE id = :id AND budget_month_id = :budget_month_id AND bill_id IS NULL
RETURNING *;

-- :name delete-one-off! :! :n
-- :doc Deletes one-off line :id (bill_id IS NULL) of budget month
-- :budget_month_id; returns rows deleted (0 or 1). A copied line is never deleted.
DELETE FROM budget_lines
WHERE id = :id AND budget_month_id = :budget_month_id AND bill_id IS NULL;

-- :name update-line-half! :<! :1
-- :doc Moves line :id of budget month :budget_month_id to half :half (this month
-- only) and returns it, or nil if that month has no such line. Works on copied
-- and one-off lines; the source bill's half is never touched.
UPDATE budget_lines
SET half = :half,
    updated_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
WHERE id = :id AND budget_month_id = :budget_month_id
RETURNING *;

-- :name update-line-balance! :<! :1
-- :doc Sets the installment figures stored on line :id of budget month
-- :budget_month_id: :balance_applied_cents (what its payment took off the bill's
-- balance) and :balance_after_cents (the balance right after it). Both are set
-- exactly as given, NULL included (a step back clears them), so no COALESCE.
-- Returns the row, or nil if that month has no such line.
UPDATE budget_lines
SET balance_applied_cents = :balance_applied_cents,
    balance_after_cents = :balance_after_cents,
    updated_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
WHERE id = :id AND budget_month_id = :budget_month_id
RETURNING *;
