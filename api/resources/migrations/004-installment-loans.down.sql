-- Drops only the four columns 004-installment-loans.up.sql added.
ALTER TABLE budget_lines DROP COLUMN balance_after_cents;
--;;
ALTER TABLE budget_lines DROP COLUMN balance_applied_cents;
--;;
ALTER TABLE bills DROP COLUMN end_date;
--;;
ALTER TABLE bills DROP COLUMN remaining_balance_cents;
