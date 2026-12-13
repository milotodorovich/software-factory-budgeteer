-- Queries for the bills table (budgeteer.db.bills). Booleans are stored as 0/1;
-- budgeteer.domain.bill maps rows to and from the API shape.

-- :name list-bills :? :*
-- :doc All bills; with :include-archived false, active bills only. Callers sort
-- with budgeteer.domain.bill/sort-bills (the order is a domain rule).
SELECT * FROM bills
WHERE active = 1 OR :include-archived = 1
ORDER BY id;

-- :name get-bill :? :1
-- :doc One bill by :id, or nil.
SELECT * FROM bills WHERE id = :id;

-- :name insert-bill! :<! :1
-- :doc Inserts a bill (active) and returns the stored row.
INSERT INTO bills (name, amount_cents, kind, due_day, due_month, half, pay_link,
                   counts_toward_leftover, remaining_balance_cents, end_date)
VALUES (:name, :amount_cents, :kind, :due_day, :due_month, :half, :pay_link,
        :counts_toward_leftover, :remaining_balance_cents, :end_date)
RETURNING *;

-- :name update-bill! :<! :1
-- :doc Replaces every editable field of bill :id and returns the row, or nil if
-- there is no such bill. Does not touch active.
UPDATE bills
SET name = :name,
    amount_cents = :amount_cents,
    kind = :kind,
    due_day = :due_day,
    due_month = :due_month,
    half = :half,
    pay_link = :pay_link,
    counts_toward_leftover = :counts_toward_leftover,
    remaining_balance_cents = :remaining_balance_cents,
    end_date = :end_date,
    updated_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
WHERE id = :id
RETURNING *;

-- :name set-bill-active! :<! :1
-- :doc Sets active (0 or 1) on bill :id and returns the row, or nil if there is
-- no such bill. Idempotent.
UPDATE bills
SET active = :active,
    updated_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
WHERE id = :id
RETURNING *;

-- :name update-bill-balance! :<! :1
-- :doc Sets the remaining balance of installment bill :id to
-- :remaining_balance_cents (computed by budgeteer.domain.loan) and returns the
-- row, or nil if there is no such installment bill. Used only inside the
-- transaction that changes a line's status, so the bill's balance and the
-- line's stored applied amount change together.
UPDATE bills
SET remaining_balance_cents = :remaining_balance_cents,
    updated_at = strftime('%Y-%m-%dT%H:%M:%fZ', 'now')
WHERE id = :id AND kind = 'installment'
RETURNING *;
