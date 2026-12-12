# Budgeteer: product spec

Source: direction grill, factory/inbox/0001-design.md (2026-12-12).

## Intent
Replace the owner's bill-paying spreadsheet with a small local web app. The owner is paid on
the 15th and the 30th and works the bills on the 16th and the 1st. They need to see, per
paycheck, which bills are due, mark each one submitted and then paid, open the website where
each bill is paid, and see what is left over. Each month is kept as its own record so the
budget's history is visible over time. The owner also uses the project to practise Clojure
architecture and library choice.

## User
One person, on their own machine. No accounts, no login, no sharing. Data never leaves the
machine; the app binds to localhost.

## Domain
- **Bill** (recurring): name, default amount (cents), due day (1–31) or, for annual bills, a
  due month and day, half (first or second; defaulted from the due day: 1–14 → first,
  15–31 → second; editable), pay link (URL, optional), kind (`monthly`, `annual`,
  `installment`), counts toward leftover (boolean, default true; false = paid from somewhere
  else, listed for reference only), active flag. Installment bills also carry a remaining
  balance (cents) and an end date.
- **Budget month** (`YYYY-MM`): a stored record created by copying the active bills: every
  monthly bill; annual bills only in their due month; installment bills only up to their end
  date. Each copied line keeps its own amount, half, due day, pay link, counts-toward-leftover
  flag, and **bill status**. Editing a recurring bill changes future months only; existing
  budget months keep what was copied.
- **Half**: first (bills due 1st–14th, paid from the paycheck on the 30th of the previous
  month, worked on the 1st) and second (bills due 15th–end, paid from the paycheck on the
  15th, worked on the 16th).
- **Income entries**: one or more per half (amount in cents, optional label), prefilled from
  the same half of the previous budget month when the month is created, editable.
- **Leftover** per half = sum of its income entries − sum of its lines' amounts where counts
  toward leftover is true. Month totals are the sums of both halves.
- **Bill status** per line in a budget month: `due` (red) → `submitted` (orange) → `paid`
  (green). The owner can step a status back to correct a mistake.
- **One-off items**: a line added to one half of one budget month only, not copied anywhere.
- **Moving a line** to the other half affects only that budget month.
- **Installment loans**: when a line for an installment bill is marked paid, its bill's
  remaining balance drops by the paid amount; after the end date the bill is no longer
  copied into new months.

## Stack and architecture
See factory/project.md (Stack, Commands, Conventions). In short: `api/` Clojure JSON API
(reitit, malli, muuntaja, Jetty, Component, Aero, next.jdbc, sqlite-jdbc, HugSQL, Ragtime,
Kaocha) serving the built `web/` (React, Vite, TypeScript, Tailwind, shadcn/ui, TanStack
Query, React Router, Vitest) on one port. Production runs in a Podman container via `bin/prod`, with the
database in `<repo>/data`, backed up with a `YYYYMMDD-HHmmSS` timestamp on every start.

## Feature map (first backlog, in order)
1. **Scaffold**: api and web skeletons, the Component system, config, migrations wiring,
   a health endpoint, a home page showing API health, `bin/test`, root `npm start`.
2. **Containers and production run** (Podman): Containerfile, compose file, `bin/prod`, `data/` mount,
   backup on start.
3. **Bills**: manage recurring bills (monthly and annual kinds; installment fields come in 8).
4. **Budget month**: create a month from the bills, two halves, income entries, totals and
   leftover.
5. **Pay run**: work a half's statuses, edit a line's amount for this month, open pay links.
6. **Month edits**: one-off items; move a line to the other half for this month.
7. **History**: list budget months, open a past one, see a bill's amount over time.
8. **Installment loans**: remaining balance and end date; balance drops on paid; stop
   copying after the end date.

Later candidates (not in the backlog): manual incidental spending against leftover, CSV
import of bank transactions, bank sync, backup retention, importing bills from the
spreadsheet.

## Risks
- Money math must be exact: integer cents, pure domain functions, direct tests. Changes to it
  escalate to the owner.
- The production database holds real history: destructive migrations escalate; backup on
  start is the safety net.
- Reviewers run the native app, not the image; the container feature must build and exercise
  the image itself with Podman (installed, machine running, podman-compose available).
- Never commit personal financial data (`data/`, `api/data/` gitignored).
