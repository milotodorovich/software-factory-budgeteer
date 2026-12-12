# Budgeteer

Budgeteer is a single-user, local web app for one person who is paid twice a month and pays
bills from each paycheck. The product spec is in `factory/specs/budgeteer.md`.

The repo has two parts, run as one process:

- `api/`: the API. Clojure, with Ring, reitit, Jetty, muuntaja, malli, Component, Aero,
  SQLite (next.jdbc), HugSQL and Ragtime. Tests use Kaocha.
- `web/`: the web app. React, Vite, TypeScript, Tailwind CSS, shadcn/ui, TanStack Query and
  React Router. Tests use Vitest and React Testing Library.

The API serves the built web app (from `api/resources/public`) and `/api/*` on one port. It
binds to `127.0.0.1` only.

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
  Migrations run on every start.
- `clojure -M:run` takes an optional profile, `dev`, `test` or `prod` (default `prod`), as an
  argument or through `BUDGETEER_PROFILE`.

`GET /api/health` returns `{"status":"ok","db":"ok"}`. If the database query fails, it
returns 503 with `{"error":"database unavailable"}`.

`data/` and `api/data/` are gitignored. Never commit real data.

To build an uberjar, run `cd api && clojure -T:build uber`. It writes
`api/target/budgeteer.jar`. Build the web app first (`npm --prefix web run build`) if the jar
should include it. Run the jar with `java -jar api/target/budgeteer.jar`.

## Test

```sh
bin/test
```

`bin/test` runs the API tests (`cd api && clojure -M:test`) and then the web tests
(`cd web && npx vitest run`). It installs the web dependencies first if they are missing. It
always runs both steps and exits non-zero if either fails.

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
    db.clj            Database component, migrations, HugSQL functions
    app.clj           App component: reitit handler, JSON errors, static and index fallback
    server.clj        WebServer component: Jetty on 127.0.0.1
    system.clj        Database -> App -> WebServer
    main.clj          -main
    routes/           one namespace per route group
web/
  src/api/            typed API functions
  src/routes/         one folder per screen, plus the layout
  src/components/ui/  shadcn/ui components
bin/test              runs every test
```

The bill status colours are Tailwind theme tokens in `web/src/index.css`: `status-due` (red),
`status-submitted` (orange) and `status-paid` (green). Use them as `bg-status-due`,
`text-status-submitted`, `border-status-paid`, and so on.
