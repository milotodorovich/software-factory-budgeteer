# Budgeteer

Budgeteer is a single-user, local web app for one person who is paid twice a month and pays
bills from each paycheck. The product spec is in `factory/specs/budgeteer.md`.

The repo has two parts, run as one process:

- `api/`: the API. Clojure, with Ring, reitit, Jetty, muuntaja, malli, Component, Aero,
  SQLite (next.jdbc), HugSQL and Ragtime. Tests use Kaocha.
- `web/`: the web app. React, Vite, TypeScript, Tailwind CSS, shadcn/ui, TanStack Query and
  React Router. Tests use Vitest and React Testing Library.

The API serves the built web app (from `api/resources/public`) and `/api/*` on one port. It
binds to `127.0.0.1` only. The one exception is inside the production container, where it
binds `0.0.0.0` and the host publishes it on `127.0.0.1` only (see
[Production run (Podman)](#production-run-podman)).

## Requirements

- Java 21 or later, and the Clojure CLI (`clojure`)
- Node.js and npm

## Run

```sh
npm start                      # http://localhost:3000/
PORT=4123 npm start            # http://localhost:4123/
BUDGETEER_DB=/path/to/budgeteer.db npm start
```

`npm start` installs the web dependencies if `web/node_modules` is missing. It then builds
the web app into `api/resources/public` and runs `cd api && clojure -M:run`.

- `PORT` sets the port. The default is 3000.
- `BUDGETEER_DB` sets the SQLite database file. The default is `data/budgeteer.db`, relative
  to `api/` (so `api/data/budgeteer.db`). The folder is created if it is missing.
  On every start, an existing database file is first backed up to `backups/` next to it
  (for the default, `api/data/backups/budgeteer-YYYYMMDD-HHmmSS.db`). Then migrations run.
- `clojure -M:run` takes an optional profile, `dev`, `test` or `prod` (default `prod`), as an
  argument or through `BUDGETEER_PROFILE`.

`GET /api/health` returns `{"status":"ok","db":"ok"}`. If the database query fails, it
returns 503 with `{"error":"database unavailable"}`.

`data/` and `api/data/` are gitignored. Never commit real data.

To build an uberjar, run `cd api && clojure -T:build uber`. It writes
`api/target/budgeteer.jar`. Build the web app first (`npm --prefix web run build`) if the jar
should include it. Run the jar with `java -jar api/target/budgeteer.jar`.

## Production run (Podman)

Production runs use a container built and run with [Podman](https://podman.io/), never
`docker`. (The `Dockerfile` uses plain syntax, so `docker build` also works.) The factory's
own test and run commands stay native.

Prerequisites:

- Podman, with its machine running (`podman machine start`).
- podman-compose, which `podman compose` uses.

Start it from the repo root (or any folder):

```sh
bin/prod                       # http://localhost:3000/
PORT=3100 bin/prod             # publish on another host port
```

`bin/prod` creates `<repo>/data` if it is missing and builds the image with
`podman build -t budgeteer .`. It stops any running Budgeteer container (`podman compose
down`) and starts a fresh one with `podman compose up -d`. Then it waits for
`/api/health` and prints `Budgeteer: http://localhost:<port>/`. Every run uses the newly
built image.

Stop it from the repo root (or any folder):

```sh
bin/stop
```

`bin/stop` runs `podman compose down`, which stops and removes the Budgeteer container. It
keeps the `budgeteer` image and `<repo>/data`, and it is safe to run when nothing is running
(it prints `Budgeteer is not running.` and exits 0).

Data and backups:

- The real database is `<repo>/data/budgeteer.db` on the host. `compose.yaml` bind-mounts
  `<repo>/data` to `/data` in the container and sets `BUDGETEER_DB=/data/budgeteer.db`.
- Every start backs up the existing database before migrations run. The backup goes to
  `<repo>/data/backups/budgeteer-YYYYMMDD-HHmmSS.db`, in local time (`bin/prod` passes the
  host's time zone as `TZ`). Two starts in the same second get `-2`, `-3` and so on.
- Native runs back up next to their own database, for example `api/data/backups/`.
- There is no retention limit. Old backups are never deleted, so prune `data/backups/` by
  hand if it grows too large.
- If the backup cannot be written, the app does not start and migrations do not run.

`BIND_HOST` sets the address the API binds to. It accepts only `127.0.0.1` (the default)
and `0.0.0.0`; any other value stops the app at start. Only the container image sets
`BIND_HOST=0.0.0.0`. Inside a container, `127.0.0.1` cannot be reached from the host, so
the API must listen on all of the container's interfaces. `compose.yaml` then publishes the
port as `127.0.0.1:${PORT:-3000}:3000`, so the app is reachable only from this machine.
Never set `BIND_HOST` for a native run.

## Test

```sh
bin/test
```

`bin/test` runs the API tests (`cd api && clojure -M:test`), then the web tests
(`cd web && npx vitest run`), then the shell script tests (`bin/test-scripts`). It installs
the web dependencies first if they are missing. It always runs all three steps and exits
non-zero if any fails. `bin/test-scripts` checks `bin/stop` against a fake `podman`, so it
needs no Podman.

You can also run each side on its own:

- `cd api && clojure -M:test`. Add `--focus budgeteer.system-test` to run one namespace.
- `cd web && npx vitest` runs in watch mode.

The API tests do not need a web build. System tests start the real Component system with the
`:test` profile, on port 0, with a temp-file SQLite database.

## Develop with the REPL

Start the API in a REPL:

```sh
cd api
clojure -M:dev                  # or jack in with the :dev alias from your editor
```

```clojure
(go)      ; start the :dev system on PORT (default 3000)
(reset)   ; reload changed code and restart the system
(stop)    ; stop the system
system    ; the running system map
```

**Route changes need `(reset)`.** The App component builds the ring handler once, when it
starts. Re-evaluating a route or handler definition does not change the running server until
you run `(reset)`.

Then start the Vite dev server for the web app, with hot reload:

```sh
cd web
npm install                     # first time only
npm run dev                     # http://localhost:5173/
```

The Vite dev server proxies `/api` to the API at `http://localhost:3000`, so start it with
`(go)` on the default port.

## Layout

```
api/
  deps.edn            aliases :run, :test, :dev, :build
  build.clj           tools.build uberjar
  tests.edn           Kaocha config
  dev/user.clj        REPL helpers: (go) (reset) (stop)
  resources/
    config.edn        Aero config, profiles :dev :test :prod
    migrations/       Ragtime migrations (NNN-name.up.sql / .down.sql)
    sql/              HugSQL query files
    public/           built web app (gitignored, written by vite build)
  src/budgeteer/
    config.clj        load-config
    db.clj            Database component: backup, migrations, HugSQL functions
    app.clj           App component: reitit handler, JSON errors, static and index fallback
    backup.clj        backup-on-start: copies the database file to backups/
    server.clj        WebServer component: Jetty on :http :host (127.0.0.1; 0.0.0.0 only in the container)
    system.clj        Database -> App -> WebServer
    main.clj          -main
    routes/           one namespace per route group
web/
  src/api/            typed API functions
  src/routes/         one folder per screen, plus the layout
  src/components/ui/  shadcn/ui components
bin/test              runs every test
bin/test-scripts      tests for the bin/ scripts (fake podman, no Podman needed)
bin/prod              production run with Podman
bin/stop              stops the production run (keeps the image and data/)
Dockerfile            web build -> uberjar -> JRE runtime (production image)
compose.yaml          podman compose service: 127.0.0.1 port, ./data mounted at /data
```

The bill status colours are Tailwind theme tokens in `web/src/index.css`: `status-due` (red),
`status-submitted` (orange) and `status-paid` (green). Use them as `bg-status-due`,
`text-status-submitted`, `border-status-paid`, and so on.
