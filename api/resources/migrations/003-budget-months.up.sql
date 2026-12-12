CREATE TABLE budget_months (
  id         INTEGER PRIMARY KEY AUTOINCREMENT,
  month      TEXT    NOT NULL UNIQUE,
  created_at TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);
--;;
-- One line per bill copied into a budget month. Every field is the line's own
-- copy, so later edits to the bill never change it. bill_id is nullable so
-- one-off lines (0007) can exist without a source bill.
CREATE TABLE budget_lines (
  id                     INTEGER PRIMARY KEY AUTOINCREMENT,
  budget_month_id        INTEGER NOT NULL REFERENCES budget_months (id),
  bill_id                INTEGER NULL REFERENCES bills (id),
  name                   TEXT    NOT NULL,
  amount_cents           INTEGER NOT NULL CHECK (amount_cents >= 0),
  due_day                INTEGER NOT NULL CHECK (due_day BETWEEN 1 AND 31),
  half                   TEXT    NOT NULL CHECK (half IN ('first', 'second')),
  pay_link               TEXT    NULL,
  counts_toward_leftover INTEGER NOT NULL DEFAULT 1 CHECK (counts_toward_leftover IN (0, 1)),
  status                 TEXT    NOT NULL DEFAULT 'due' CHECK (status IN ('due', 'submitted', 'paid')),
  created_at             TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
  updated_at             TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);
--;;
CREATE INDEX budget_lines_budget_month_id ON budget_lines (budget_month_id);
--;;
CREATE TABLE income_entries (
  id              INTEGER PRIMARY KEY AUTOINCREMENT,
  budget_month_id INTEGER NOT NULL REFERENCES budget_months (id),
  half            TEXT    NOT NULL CHECK (half IN ('first', 'second')),
  amount_cents    INTEGER NOT NULL CHECK (amount_cents >= 0),
  label           TEXT    NULL,
  created_at      TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
  updated_at      TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);
--;;
CREATE INDEX income_entries_budget_month_id ON income_entries (budget_month_id);
