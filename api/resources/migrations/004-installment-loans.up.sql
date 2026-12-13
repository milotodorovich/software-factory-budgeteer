-- 0009-installment-loans: an installment bill's remaining balance and end date,
-- and on each budget line the part of a payment applied to that balance and the
-- balance left right after it. All four columns are new and nullable: monthly
-- and annual bills, one-off lines and unpaid lines keep NULL.
ALTER TABLE bills ADD COLUMN remaining_balance_cents INTEGER NULL
  CHECK (remaining_balance_cents IS NULL OR remaining_balance_cents >= 0);
--;;
ALTER TABLE bills ADD COLUMN end_date TEXT NULL;
--;;
ALTER TABLE budget_lines ADD COLUMN balance_applied_cents INTEGER NULL
  CHECK (balance_applied_cents IS NULL OR balance_applied_cents >= 0);
--;;
ALTER TABLE budget_lines ADD COLUMN balance_after_cents INTEGER NULL
  CHECK (balance_after_cents IS NULL OR balance_after_cents >= 0);
