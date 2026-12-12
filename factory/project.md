# Budgeteer
main: main
max-parallel: 1

## Product
Budgeteer is a single-user, local web app (no login) for one person who is paid twice a month
(the 15th and the 30th) and pays bills from each paycheck. Each **budget month** is its own
stored record with two **halves**: bills due the 1st–14th (paid from the paycheck on the 30th,
worked on the 1st) and bills due the 15th–end (paid from the paycheck on the 15th, worked on
the 16th). In a **pay run** the owner moves each bill from due (red) to submitted (orange) to
paid (green), opening its pay link, and sees each half's **leftover**: income entries minus
the bills that count toward leftover. Past budget months are the history.
Full product spec: factory/specs/budgeteer.md. Use the terms defined there (Bill, Paycheck,
Half, Budget month, Leftover, Bill status, Pay run) in code, UI copy, and tests.

## Stack
- `api/`: Clojure (Clojure CLI, `deps.edn`, tools.build for the uberjar). Ring + reitit +
  Jetty adapter; muuntaja for JSON; malli for request/response coercion. Stuart Sierra's
  Component for the system (Database → App → WebServer), Aero for config
  (`resources/config.edn`, `#profile` dev/test/prod, `#env PORT`). SQLite via next.jdbc +
  sqlite-jdbc; HugSQL for queries (`.sql` files under `resources/sql/`); Ragtime for
  migrations (`resources/migrations/`). Tests with Kaocha.
- `web/`: React + Vite + TypeScript. Tailwind CSS + shadcn/ui. TanStack Query for all
  server data, React Router for screens, no global store. Tests with Vitest + React Testing
  Library.
- One process: the API serves the built web app (from `api/resources/public`) and `/api/*`
  on one port. In development, Vite's dev server proxies `/api` to a REPL-started API.
- Containers: Podman (Docker-compatible CLI; `podman build`, `podman compose` via
  podman-compose), never `docker`. A multi-stage `Dockerfile` and a `.dockerignore`, kept portable to
  Docker (web build → uberjar → JRE
  runtime) for production runs only; the factory's test and run commands are native.

## Commands
test: bin/test
run: npm start
url: http://localhost:$PORT/

`bin/test` runs `cd api && clojure -M:test` (Kaocha) then `cd web && npx vitest run`, and
fails if either fails. `npm start` (root package.json) builds `web/` into
`api/resources/public`, then runs `cd api && clojure -M:run`, which reads `PORT`, opens the
database at `$BUDGETEER_DB` (default `api/data/budgeteer.db`), and runs migrations on start.
Production runs use `bin/prod` (Podman, `<repo>/data` mounted, database
`data/budgeteer.db`, backed up to `data/backups/budgeteer-YYYYMMDD-HHmmSS.db` on every start).

## Conventions
- Money is integer cents everywhere (database, API, web state); format only at display.
- Dates are ISO strings (`YYYY-MM-DD`); a budget month is identified as `YYYY-MM`.
- API routes live under `/api`, JSON in and out, every route has malli request and response
  schemas. Errors are `{"error": "<message>"}` with a 4xx/5xx status.
- Handlers are thin: parse → call a pure domain function → persist via HugSQL functions.
  Keep budget rules (copying bills into a month, totals, leftover, loan balances) in pure
  functions in `budgeteer.domain.*` namespaces with unit tests that need no database.
- Prefer idiomatic Clojure libraries over raw Java interop (e.g. `clojure.java.io` or
  babashka/fs for files and IO, a Clojure time library such as tick or clojure.java-time
  for dates and times). Use Java interop only when no reasonable Clojure wrapper exists,
  and say why in a comment. When adding a library, name it and the alternatives
  considered in build.md: the owner uses this project to practise choosing libraries.
- Database access only through HugSQL query functions; never build SQL strings. One
  migration per change, up and down, additive where possible.
- System tests start the Component system with the `:test` profile and a temp-file SQLite.
- Web: one folder per screen under `web/src/routes/`; API calls in `web/src/api/` as typed
  functions used by TanStack Query hooks; compose shadcn/ui components rather than editing
  them ad hoc. Bill status colours are three Tailwind tokens (`status-due` red,
  `status-submitted` orange, `status-paid` green) used everywhere a status shows.
- The app binds to localhost only. Never commit real data: `data/` and `api/data/` are
  gitignored.
- Every feature ships tests on both sides it touches; `bin/test` must pass before commit.

## High-risk
The approver must escalate (never merge) any change that includes:
- new infrastructure, or a major architectural change (always);
- a migration that changes or drops existing columns or tables (purely additive migrations
  are fine);
- a change to money math: leftover, half or month totals, loan balances, or the copy of
  bills into a new budget month;
- binding the app beyond localhost, or any network call to an outside service.
New dependencies do not escalate on their own.
