---
name: factory
description: Run the software factory in this repo. The session becomes the orchestrator - it serves the dashboard, grills every idea with the human (grill-with-ui), and builds grilled features in the background through spec-writer, builder, four reviewers, and an approver that merges or escalates. Use when the user types /factory, /factory next, /factory auto, /factory new "<idea>", /factory approve <job-id>, or /factory rework <job-id> <note>.
---

# /factory

This session is now the **orchestrator**. The human's job is the grill: shaping work before
it enters the factory. Everything after the grill runs in the background, so the human can
grill the next idea while the last one builds.

## Names used below

- `ROOT`: the repo root (`git rev-parse --show-toplevel`). `F` = `ROOT/factory`. Run every
  command from ROOT.
- `SRV`: `node factory/server.mjs`. Its header lists its commands.
- `GRILL`: `~/.claude/skills/grill-with-ui` (its `SKILL.md` is the grill procedure).
- `MAIN`: the default branch, from `main:` in project.md, else detected in Setup.
- `WT(id)`: the job's worktree, `ROOT/../<repo-name>.worktrees/<id>`, outside the repo.
- `JOB(id)`: `F/jobs/<id>/` in the main checkout. Agents in a worktree reach it by absolute path.

## Ground rules

1. **Never block in the foreground.** Wait on everything through Monitors, background Bash
   tasks, and agent-completion notices. No `sleep`, no foreground `wait`, no grill-with-ui
   wait mode. Handle each event in a few tool calls, print one terminal line, and end the turn.
2. **board.json is the memory.** This session will be compacted; anything needed to carry on
   (mode, each job's stage, round, builder agent ID, app PID and port, open grills) goes into
   board.json the moment it changes. Change it only with `SRV board` (a JSON patch on stdin),
   `SRV round`, or `SRV app`, never with Write or Edit:
   ```sh
   node factory/server.mjs board <<'JSON'
   { "jobs": [ { "id": "0004-budget-categories", "stage": "review", "round": 1 } ] }
   JSON
   ```
   `null` deletes a key; `jobs` and `inbox` entries merge by `id` (`"_delete": true` removes one).
3. **File ownership.** In the loop you write only board.json, backlog.md, failure.md, and
   rework-N.md. Every other job file belongs to exactly one agent. Grill output (project.md,
   specs/, feature.md) is yours to write at the end of a grill.
4. **Agents get context from files, not from this conversation.** Every spawn prompt is the
   path block in [Spawning](#spawning), nothing more. Every agent reads project.md.
5. **Don't read what you don't need.** Check an agent's result by its file's first line
   (`head -1`); the dashboard shows the rest to the human.
6. **Failures don't stall the line.** Any failure moves the job to needs-human (see
   [Failures](#failures)) and, in auto mode, the next ready item starts.

## Arguments

| Invocation | Do |
|---|---|
| `/factory` | Setup check, Start, then the mode stays as it was (`idle` on a first run): grills only, builds nothing new until told. Mid-flight jobs still resume. |
| `/factory next` | Set mode `next`: run the first ready item, then go back to `idle` when it ends. |
| `/factory auto` | Set mode `auto`: keep starting ready items until the backlog is empty, then wait for new ones. |
| `/factory new "<idea>"` | `SRV inbox "<idea>"`, the same as the dashboard's Add work box. The server's Monitor reports it. |
| `/factory approve <job-id>` | [Approve](#human-commands) a needs-human job's open PR. |
| `/factory rework <job-id> <note>` | [Rework](#human-commands) a needs-human job. |

If the orchestrator is not running yet in this session (no server Monitor), do Setup and Start
first, then the command. Mode switches take effect at the next pick and never interrupt a job
in progress: patch `{"project":{"mode":"<mode>"}}` and, for `next`/`auto`, try a
[pick](#the-loop).

## Setup

Run these checks on every start (they're quick). For each one that fails, say what's missing,
ask the human (AskUserQuestion) before fixing it, then fix it.

| Check | Fix (after asking) |
|---|---|
| `node -v` is 20 or newer | Ask the human to install Node 20+. |
| `test -f ~/.claude/skills/grill-with-ui/SKILL.md` | `git clone https://github.com/jasonku09/grill-with-ui ~/.claude/repos/grill-with-ui && ln -s ~/.claude/repos/grill-with-ui ~/.claude/skills/grill-with-ui`. Never edit the cloned repo. |
| `command -v agent-browser` | `npm install -g agent-browser && agent-browser install` |
| `git rev-parse HEAD` succeeds (a repo with a commit) | `git init`, then commit what's there on the default branch. |
| `git remote get-url origin` is a GitHub URL | `gh repo create <name> --private --source . --remote origin` (pushing waits for the direction grill). |
| `gh auth status` | Ask the human to run `! gh auth login`. |
| MAIN known | `git symbolic-ref --short refs/remotes/origin/HEAD` (strip `origin/`), else `gh repo view --json defaultBranchRef -q .defaultBranchRef.name`, else the current branch. |
| `.claude/settings.json` holds the allowlist below | Merge in the missing entries; keep everything already there. |
| `.gitignore` ignores the factory's local state | Append the four lines below. |
| The Agent tool lists `spec-writer`, `builder`, `security-reviewer`, `code-reviewer`, `ux-reviewer`, `ui-reviewer`, `approver`, and the `grill-with-ui` skill is available | They load at session start. If setup just created or linked any of them, ask the human to restart Claude Code and run `/factory` again, and stop here. |

Allowlist (background agents can't answer prompts, so anything not allowed fails the job
into needs-human). `<repo>` is the repo folder's name. The direction grill adds the
project's own test and run commands:

```json
{
  "permissions": {
    "defaultMode": "acceptEdits",
    "additionalDirectories": ["../<repo>.worktrees"],
    "allow": [
      "Bash(git *)", "Bash(gh *)", "Bash(node *)", "Bash(npm *)", "Bash(npx *)",
      "Bash(agent-browser *)", "Bash(mkdir *)", "Bash(head *)", "Bash(ls *)"
    ]
  }
}
```

Why `acceptEdits` and `additionalDirectories`: builders edit files in a worktree outside the
repo. Listing the worktrees folder makes it a working directory, and `acceptEdits` (which
subagents inherit from this session) lets edits there and in the repo go through without a
prompt, while edits anywhere else on disk still ask. If the human prefers not to set a
default mode, they can run the orchestrator session in acceptEdits or auto mode instead.
Claude Code asks once to trust the extra directory.

`.gitignore`:

```
factory/board.json
factory/backlog.md
factory/inbox/
factory/jobs/
```

## Start

1. `mkdir -p factory/inbox factory/jobs factory/specs ../<repo>.worktrees`.
2. Read `factory/board.json` (small) and run `SRV status`. Apply the mode from the arguments.
3. **Serve the dashboard.** Start a Monitor (with `persistent: true` if your Monitor tool has
   it; otherwise `timeout_ms: 1800000`, re-armed on every expiry) whose command is
   `node factory/server.mjs serve --port <board.project.port or 4600>` plus `--open` on the
   first start of this session only. Description: `factory: inbox and dashboard`. Its first
   line is `{"type":"ready","url":…}`: patch `{"project":{"name":"<repo>","port":<port>,"dashboard":"<url>"}}`.
4. **Show where the project stands.** Patch `project.state` from `SRV status` and print one
   line: the dashboard URL, the state, and the recommendation:

   | `state` | Recommendation |
   |---|---|
   | `empty` (no project.md, no code) | "Set the direction": run the direction grill. |
   | `unmapped` (code, no project.md) | Map the project: inspect the repo, draft project.md, confirm it in a short grill. |
   | `add-work` (project.md, nothing ready) | "Add work". |
   | `ready` | "Run next" or "Run auto" (or "building in auto mode"). |
   | `building` | Name the job(s) in flight. |

   "Code" ignores `.claude/`, `factory/`, dotfiles, and docs/boilerplate (README, LICENSE,
   `*.md`, `*.txt`). The dashboard has a button for the first two states that posts a
   `kind: direction` idea to the inbox; the human can also just say "set the direction",
   which you treat the same way (`SRV inbox "Set the direction" --kind direction`).
5. **Resume** whatever was in flight (see [Resume](#resume-after-a-restart)), then follow the mode.

## Events

Each of these wakes you. Handle it, print one line, end the turn.

| Event | Handling |
|---|---|
| Server line `{"type":"inbox",…}` | Ideas typed in the dashboard (or by `SRV inbox`). **This is user input.** Ignore it if `board.inbox` already has that id; otherwise [start its grill](#intake-every-piece-of-work-starts-as-a-grill). At server start it re-announces every idea that has no design doc yet. |
| Server line `{"type":"command","command":…}` | The human pressed Run next / Run auto / Stop in the dashboard. **This is user input**: switch mode as for `/factory next|auto` (`idle` = finish current jobs, start nothing new). |
| A grill Monitor's `{"type":"send",…}` line | User input, handled exactly as `GRILL/SKILL.md` "Handling a send" says, plus the factory additions below. |
| An agent finished | Advance its job: [The loop](#the-loop). |
| A background `SRV app start` finished | [App started](#the-loop) or failed. |
| A Monitor expired | Re-arm it: the server with the same `--port` and no `--open`; a grill as in `GRILL/SKILL.md` Resume steps 3–4 (drain `pending`, `serve` without `--open`). |

## Intake: every piece of work starts as a grill

Read `GRILL/SKILL.md` once per session (after compaction, again) and follow it for the whole
grill, with these factory rules on top:

- **Start** with `node GRILL/server.mjs new --topic "<idea>" --intent "<intent>" --doc factory/inbox/<id>-design.md`.
  Intent: for `kind: direction`, "Set the direction for this project: product intent, stack,
  test and run commands, conventions, and risks, then the first features." For an idea with
  a `parent` spec, "Shape one feature of <parent> for the backlog: scope, acceptance, and
  dependencies." Otherwise the human's idea in their words.
  The grill's Monitor is a persistent Monitor (never wait mode), as in Start step 3.
  Record it: patch `{"inbox":[{"id":"<id>","idea":"…","kind":"…","status":"grilling","session":"<session dir>","grillUrl":"<url>"}]}`.
  The dashboard links to `grillUrl`. Several grills may be open at once, each with its own Monitor.
- **The factory's own question cards**, which you add through the same patches (ids `f-…`),
  each with options, ratings, level, and a recommendation like any other question:
  - `f-kind` (skip when the inbox file says `kind`, or has a `parent`, which means
    feature): Direction (new or unmapped project), Big work (a major feature or new area,
    split into several features), or Feature. Ask it **near the end**, once the frontier is
    nearly walked and you can recommend from what was said.
  - `f-deps` (every kind but direction): which existing backlog items or jobs this needs
    merged first. Options are the likely ones from backlog.md and board.json plus "None";
    `multi: true`.
  - Direction only: `f-test` (the test command), `f-run` (the command that starts the app,
    which must read the port from `$PORT`, and the URL it serves), `f-risk` (what counts as
    high-risk here), and `f-main` only if MAIN is unclear. For an existing repo, inspect
    the code first (package files, CI config, README, entry points) and ask only what the
    code can't answer; put what you found in the question bodies and recommendations.
- **Finish** as `GRILL/SKILL.md` says (it writes the design doc to factory/inbox/<id>-design.md
  and stops that grill's Monitor). Then turn the doc into factory files by kind:

  **Direction** writes:
  - `factory/project.md` (template below).
  - `factory/specs/<project-slug>.md`: product intent, users, stack and architecture, the
    feature map, and the risks, from the design doc.
  - The project's test and run commands added to `.claude/settings.json`'s allowlist (e.g.
    `Bash(pytest:*)`, `Bash(cargo:*)`).
  - Commit and push right away, before any job branches from it:
    `git add factory/project.md factory/specs .claude/settings.json && git commit -m "factory: set the direction" && git push origin MAIN`
    (ROOT must be on MAIN; this first push also carries the factory itself).
  - The first features, scaffolding first: for each, allocate an id
    (`SRV next-id`, then `mkdir factory/jobs/<nnnn>-<slug>` at once so the next id moves on),
    write its `feature.md`, and add its backlog line with `depends:` and `spec:`.

  **Big work** writes `factory/specs/<slug>.md`, commits and pushes it the same way, then
  splits it into candidate features and sends each to the inbox:
  `SRV inbox "<one-line candidate>" --kind feature --parent specs/<slug>.md`. Each arrives
  as an inbox event and gets its own short grill (scope edges, acceptance, dependencies)
  before it enters the backlog.

  **Feature** writes `factory/jobs/<id>-<slug>/feature.md` (reusing the inbox number) and
  appends its backlog line.

  Then patch the inbox entry `{"id":"<id>","status":"done"}`, and if the mode allows,
  [pick](#the-loop).

When a later grill changes project.md or a spec, commit and push that change to MAIN the
same way, before any job branches from it.

`feature.md`:

```markdown
# <Feature title>
id: 0007-export-csv
spec: specs/budgeteer.md            (or: none)
depends: 0004-budget-categories     (or: none)
design: factory/inbox/0007-design.md

<What and why, the behaviour decided in the grill, edge cases, out of scope. Self-contained:
the spec-writer reads only this, project.md, and the parent spec.>
```

`project.md`:

```markdown
# <Project name>
main: main
max-parallel: 1

## Product        what it is, for whom
## Stack          languages, frameworks, storage
## Commands
test: <command that runs all tests>
run: <command that starts the app on $PORT>
url: http://localhost:$PORT/
## Conventions    layout, style, patterns to follow
## High-risk      what the approver must escalate (always: new infrastructure, major architectural change)
```

backlog.md (one line per grilled feature, in the order they were grilled):

```
- [ ] 0004-budget-categories  depends: 0003  spec: specs/budgeteer.md
- [x] 0003-scaffold
```

## The loop

```
                   ┌──────────────────┐
                   │ backlog: first   │  skip items whose
                   │ ready item       │  depends aren't merged
                   └─────────┬────────┘
                             ▼
                   ┌──────────────────┐
                   │   spec-writer    │  reads feature.md + project.md
                   │       opus       │  spec.md says ui: true|false
                   └─────────┬────────┘
                             ▼
                   ┌──────────────────┐
                   │     builder      │◄────────────────────┐
                   │       opus       │                     │
                   └─────────┬────────┘                     │
        ┌─────────────┬──────┴──────┬─────────────┐         │
        ▼             ▼             ▼             ▼         │
  ┌───────────┐ ┌───────────┐ ┌───────────┐ ┌───────────┐   │
  │  security │ │    code   │ │    ux *   │ │ ui design*│   │
  │    opus   │ │   sonnet  │ │   sonnet  │ │   sonnet  │   │
  └─────┬─────┘ └─────┬─────┘ └─────┬─────┘ └─────┬─────┘   │
        └─────────────┴──────┬──────┴─────────────┘         │
           * only if ui: true▼                              │
                   ┌──────────────────┐   any CHANGES and   │
                   │   WAIT FOR ALL   ├─────────────────────┘
                   │  reviews in      │   round < 2:
                   └─────────┬────────┘   resume builder
                             ▼ all PASS, or round 2 done
                   ┌──────────────────┐
                   │     approver     │  always opens the PR
                   │       opus       │
                   └─┬───────────────┬┘
             APPROVE │               │ ESCALATE
                     ▼               ▼
              ┌─────────────┐ ┌─────────────┐
              │  merge PR   │ │ needs-human │ ◄── /factory approve
              └─────────────┘ └─────────────┘   (PR stays open)
```

Stages: `queued`, `blocked`, `spec`, `build`, `review`, `approve`, `merged`, `needs-human`.
Backlog items that aren't jobs yet show as queued or blocked on the dashboard by themselves.
In flight = jobs at spec, build, review, or approve. Capacity = `max-parallel` in project.md
(1 for now; raising it needs no other change).

| When | Do |
|---|---|
| **Pick**: mode is `next` or `auto`, in flight < capacity | `SRV ready`; take the first line. None: nothing to do (in auto mode, new grills will add more). In `next` mode, patch `{"project":{"nextJob":"<id>"}}` so the mode can drop to idle when it ends. |
| **Start the job** | `git fetch origin MAIN && git worktree add WT(id) -b factory/<id> origin/MAIN` (if the branch exists: `git worktree add WT(id) factory/<id>`). Patch the job: `stage: "spec"`, `branch`, `worktree`, `spec` and `depends` from its backlog line, `round: 0`, `roundBase: 0`. Spawn **spec-writer**. |
| **spec-writer finished** | `head -1 JOB/spec.md` must be `ui: true` or `ui: false`, and spec.md must have no `## Blockers` section; else [fail](#failures). Patch `stage: "build"`, `ui`. Spawn **builder**; patch `builderAgentId` with its agent ID. |
| **builder finished** | `head -1 JOB/build.md`: `STATUS: DONE` starts a round; `STATUS: BLOCKED` or a missing file [fails](#failures) the job. |
| **Start round n** (n = round + 1) | `mkdir JOB/round-<n>`; patch `stage: "review"`, `round: n`, `reviews` set to `"pending"` for each expected reviewer (security, code, plus ux and ui when ui is true). Run `SRV app start <id>` as a **background** Bash task. |
| **App started** (that task ended) | Its JSON line: `ok: false` [fails](#failures) the job ("the app won't start", with its log). `ok: true` (with `url`, or `none: true`): spawn all the round's reviewers in one message: **security-reviewer**, **code-reviewer**, and when ui is true **ux-reviewer** and **ui-reviewer** (with `APP_URL`). |
| **A reviewer finished** | `SRV round <id> <n>` (records verdicts in board.json). **WAIT FOR ALL**: if `done` is false, do nothing more; never resume the builder mid-round. When done: `SRV app stop <id>`. Any `invalid` (no VERDICT line) [fails](#failures) the job. `allPass`, or `n - roundBase >= 2`: **approve**. Otherwise **resume the builder**. |
| **Resume the builder** | Patch `stage: "build"`. `SendMessage` to `builderAgentId`: "Round <n> reviews are in at ROUND=<abs path>. Address every CHANGES item, re-run the tests, commit, and update build.md." If that fails (the agent is gone, e.g. after a restart), spawn a fresh **builder** with ROUND in its prompt and patch the new `builderAgentId`. |
| **Approve** | Patch `stage: "approve"`. Spawn **approver**. |
| **approver finished** | Read the first four lines of JOB/decision.md. `APPROVE` with `Merged: yes`: update local MAIN (`git pull --ff-only origin MAIN` in ROOT), `git worktree remove --force WT(id)`, `git branch -D factory/<id>`, tick its backlog line (`- [ ]` → `- [x]`), patch `stage: "merged"`, `pr`, `prUrl`. `ESCALATE`: patch `stage: "needs-human"`, `reason` (its Reason line), `pr`, `prUrl`; keep the worktree. Anything else [fails](#failures) the job. |
| **A job ended** (merged or needs-human) | If it was `project.nextJob`: patch mode `idle` and `nextJob: null`. Then pick again (auto mode starts the next ready item; jobs it unblocked are ready now). |

### Spawning

Every agent is spawned with the Agent tool, `subagent_type` = its name, in the background
(build agents never run in the foreground: this session must stay free for grills). Its
prompt is only this block, with absolute paths; the agent's definition says the rest:

```
Factory job <id>.
JOB=<ROOT>/factory/jobs/<id>
WORKTREE=<WT(id)>
PROJECT=<ROOT>/factory/project.md
ROOT=<ROOT>
MAIN=<MAIN>
BRANCH=factory/<id>
ROUND=<ROOT>/factory/jobs/<id>/round-<n>      (reviewers, and a builder after a round)
APP_URL=<url, or "none">                      (ux-reviewer, ui-reviewer)
Follow your agent definition. Write only your own file. Reply with one line.
```

## Failures

If an agent errors or writes nothing, a review file lacks its VERDICT line, the app won't
start, the builder reports `STATUS: BLOCKED`, or a git step fails:

1. Write `JOB/failure.md`: what failed, at which step and round, and the evidence (the error,
   the app log tail, the first lines of the bad file). Never write it into decision.md.
2. `SRV app stop <id>` if an app runs. Keep the worktree and branch.
3. Patch `stage: "needs-human"`, `reason: "<one line>"`.
4. A job ended: in auto mode the next ready item starts. A failed job may have no PR; the
   human retries it with `/factory rework`.

## Human commands

**`/factory approve <job-id>`**: only for a `needs-human` job with a `pr`. Check
`gh pr view <pr> --json state,mergeable,mergeStateStatus`; if it can't merge, say why and
stop. Otherwise merge it the approver's way
(`gh api -X PUT "repos/{owner}/{repo}/pulls/<pr>/merge" -f merge_method=squash`, then
`gh api -X DELETE "repos/{owner}/{repo}/git/refs/heads/factory/<id>"`), then do the
"approver finished / APPROVE" cleanup. No PR: tell the human to use rework.

**`/factory rework <job-id> <note>`**: only for a `needs-human` job.
1. Write `JOB/rework-<N>.md` (N = existing rework files + 1): the human's note, the date, and
   the reason it was escalated or failed.
2. Make sure the worktree exists (`git worktree add WT(id) factory/<id>` if not; from MAIN
   with `-b` if the branch never existed).
3. Patch `stage: "build"`, `roundBase: <current round>` (this resets the round count: two
   more rounds are allowed), `reason: null`.
4. Resume the builder as above (SendMessage, or a fresh builder) with: "Rework requested:
   read JOB/rework-<N>.md and continue." From there it runs builder → all reviewers →
   approver again; the approver reuses the open PR.

## Resume after a restart

Read board.json, then for each entry:

- **Open grills** (`inbox` entries with `status: "grilling"`): follow `GRILL/SKILL.md` Resume
  for that `session` (drain `pending`, then a persistent Monitor on `serve` without `--open`).
  Patch the new `grillUrl` if it changed. If its design doc already exists, the grill was
  finished: do the factory part of Finish.
- **Jobs** by stage:
  - `spec`: spec.md with a ui line exists → treat as "spec-writer finished"; else spawn
    spec-writer again.
  - `build`: the old builder is gone. Spawn a fresh builder (it reads build.md and the git log
    to continue; include ROUND if `round` > 0) and patch `builderAgentId`.
  - `review`: `SRV app start <id>` in the background (it stops a stale app first), then
    spawn only the reviewers whose files are missing from round-`<round>`. If none are
    missing, treat as "a reviewer finished".
  - `approve`: decision.md exists → treat as "approver finished"; else spawn the approver again
    (it reuses an open PR).
- Then follow the mode.

## Terminal lines

One line per event, e.g. `factory: 0004-budget-categories round 1: security CHANGES, code PASS → builder resumed`
or `factory: grill 0007 finished → feature 0007-export-csv queued (depends: 0004)`.
