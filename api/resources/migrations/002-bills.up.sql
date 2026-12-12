CREATE TABLE bills (
  id                     INTEGER PRIMARY KEY AUTOINCREMENT,
  name                   TEXT    NOT NULL,
  amount_cents           INTEGER NOT NULL CHECK (amount_cents >= 0),
  -- 'installment' leaves room for 0009-installment-loans, whose balance and end
  -- date arrive in a later additive migration. The API rejects it for now.
  kind                   TEXT    NOT NULL CHECK (kind IN ('monthly', 'annual', 'installment')),
  due_day                INTEGER NOT NULL CHECK (due_day BETWEEN 1 AND 31),
  due_month              INTEGER NULL CHECK (due_month IS NULL OR due_month BETWEEN 1 AND 12),
  half                   TEXT    NOT NULL CHECK (half IN ('first', 'second')),
  pay_link               TEXT    NULL,
  counts_toward_leftover INTEGER NOT NULL DEFAULT 1 CHECK (counts_toward_leftover IN (0, 1)),
  active                 INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1)),
  created_at             TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now')),
  updated_at             TEXT    NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ', 'now'))
);
