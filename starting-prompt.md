Build a simple, visual "software factory" in this repo using a Claude Code skill,
subagents, markdown files, and a tiny Node server. Keep it small: a viewer should
understand the whole thing in a few minutes. This prompt must work in any repo,
empty or existing, so nothing in the factory may assume a language or framework.
Everything project-specific lives in factory/project.md.

The human's job is the grill: shaping work before it enters the factory. In auto mode,
everything after the grill runs hands-off in the background, while the human grills
the next idea.

## Setup (first run of /factory)

Check each item and, after asking, fix what's missing:
- Node 20+.
- grill-with-ui skill: `git clone https://github.com/jasonku09/grill-with-ui` and
  symlink it into ~/.claude/skills/grill-with-ui (skip if already there).
- agent-browser: `npm install -g agent-browser && agent-browser install`.
- A git repo with at least one commit on the default branch, a GitHub remote, and
  `gh` logged in. Detect the default branch (main, master, trunk...); "main" in this
  prompt means that branch.
- Permissions for hands-off work: write an allowlist to .claude/settings.json for
  git, gh, node/npm, and agent-browser. The direction grill adds the project's own
  test and run commands from project.md. Background agents can't ask, so anything
  not allowed fails the job into needs-human.
- If setup created or linked skills or agents, ask the human to restart the session
  so Claude Code loads them (agent types and their model: lines load at startup).

## The orchestrator

The factory is one skill, /factory. Whichever Claude Code session runs it becomes the
orchestrator and stays running: it starts the Node server, watches factory/inbox/,
runs grills with the human, and runs builds in the background according to its mode
(see Commands). It spawns every agent and is the only writer of factory/board.json
and factory/backlog.md. If the session closes, ideas wait in the inbox and the next
/factory picks up there.

The orchestrator never blocks in the foreground. It waits on everything (grill
answers, inbox, background agents, the app starting) through persistent Monitors and
agent-completion notices, so a grill tab left unanswered never stalls a build. Require
a persistent Monitor; don't use grill-with-ui's foreground wait mode.

The session will be long and will be compacted, so nothing important may live only in
the conversation: board.json holds everything needed to rebuild state (mode, each
job's stage, round, builder agent ID, app PID and port, open grills).

On restart, /factory resumes jobs that were mid-flight (respawning the builder from
the job folder if needed) and then follows the mode it was started with.

## Startup: where does the project stand?

/factory starts the server, opens the dashboard, and shows one of these states as a
banner with a recommended next step:

| State                          | Recommendation                                  |
|--------------------------------|-------------------------------------------------|
| Empty repo, no project.md      | "Set the direction": run the direction grill    |
| Code exists, no project.md     | Inspect the repo, draft project.md, confirm it in a short grill |

"Code exists" ignores the factory's own files (.claude/, factory/) and repo
boilerplate (README, LICENSE, .gitignore, dotfiles).
| project.md, backlog empty      | "Add work"                                      |
| Backlog has ready items        | "Run next" or "Run auto" (already building in auto mode) |

## Intake: every piece of work starts as a grill

The dashboard's "Add work" box posts a one-line idea to the server, which saves it as
factory/inbox/<nnnn>.md. The orchestrator picks it up and opens a grill-with-ui session
with --doc set to factory/inbox/<nnnn>-design.md. Don't modify the cloned
grill-with-ui repo: the orchestrator adds the factory's own questions (kind of work,
dependencies, and for direction grills the test/run commands) through the topic,
intent, and its own question cards. Several grills may be open at once. After the
human presses Finish, the orchestrator turns the design doc into the factory files
below. The grill decides near the end which kind of work it is:

- **Direction** (new or unmapped project). The architecture interview: product
  intent, stack, test command, how to run the app, conventions, what's high-risk.
  Writes factory/project.md and factory/specs/<project>.md, then breaks the spec into
  first features (scaffolding first). For an existing repo, inspect the code first and
  grill only what the code can't answer.
- **Big work** (major feature or new area). Writes factory/specs/<slug>.md, then breaks
  it into candidate features. Each candidate gets its own short grill before it
  enters the backlog.
- **Feature**. Writes factory/jobs/<id>/feature.md and adds a backlog line.

Each grill records the feature's dependencies on other jobs. Backlog format:

    - [ ] 0004-budget-categories  depends: 0003  spec: specs/budgeteer.md
    - [x] 0003-scaffold

## The loop (edit this to change the factory)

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

## Approver risk rules

The approver opens a PR from factory/<job-id> to main, then decides:
- APPROVE (merge it) only if every review passed and the change is low-risk.
- ESCALATE if any review still says CHANGES after round 2, or the change is high-risk:
  new infrastructure (database, queue, external service, new deployable), a major
  architectural change, or anything project.md lists as high-risk.
- ESCALATE if the PR can't merge cleanly, or branch protection or required checks
  block the merge.
- Merge on GitHub and delete the remote branch (not `gh pr merge --delete-branch`,
  which tries to check out main locally). Then update local main and remove the
  job's worktree.
decision.md starts with APPROVE or ESCALATE, then gives the reason in a few lines.

## What's in git

- Committed: the factory itself (.claude/, factory/server.mjs, factory/dashboard.html),
  factory/project.md, and factory/specs/. When a grill changes project.md or a spec,
  the orchestrator commits and pushes that change to main right away, before any job
  branches from it, so worktrees always see current project files.
- Local and gitignored: factory/board.json, factory/backlog.md, factory/inbox/, and
  factory/jobs/. Agents in a worktree reach job files by absolute path in the main
  checkout.
- The audit trail lives in the PR: the approver writes the PR description as a short
  summary of the spec, each round's review verdicts, and its decision.

## Running the app for reviews

The builder ends build.md with a "Run" section: the command to start the app and the
URL it serves. Before a review round the orchestrator starts the app; after the round
it stops it, starting it in the background so nothing blocks. UX and UI reviewers
drive the app with agent-browser, each in its own named session that includes the job
ID (`--session <job-id>-ux`, `--session <job-id>-ui`) so they don't interfere, even
across parallel jobs. They may save screenshots into the round folder.

## Failures don't stall the line

If an agent errors, a review file lacks its VERDICT line, the app won't start, or the
builder can't get tests passing, the job moves to needs-human. The orchestrator
writes the reason to jobs/<job-id>/failure.md (its own file, not the approver's
decision.md), and in auto mode starts the next ready item. A failed job may have no
PR; the human uses /factory rework to retry it.

## Target file system

.claude/
  skills/factory/SKILL.md          # the orchestrator's instructions
  agents/                          # one file per agent in the loop
factory/
  server.mjs                       # serves dashboard, board, job files; POST /inbox
  dashboard.html                   # visual board, polls board.json
  board.json                       # durable state, drives the dashboard
  project.md                       # stack, test/run commands, conventions, risk notes
  backlog.md                       # queue of grilled features, with depends
  inbox/                           # raw ideas waiting for a grill
  specs/<slug>.md                  # direction and big-work specs
  jobs/0004-budget-categories/     # one folder per job
    feature.md                     # grill output
    spec.md
    build.md
    round-1/                       # one folder per review round,
      review-security.md           # one file per reviewer
      review-code.md
      review-ux.md                 # only if ui: true
      review-ui.md
    decision.md                    # approver's verdict
    failure.md                     # orchestrator, only if the job failed
    rework-1.md                    # orchestrator, the human's rework note
../<repo>.worktrees/0004-budget-categories/  # the job's git worktree, outside the repo

## Example files

.claude/agents/<name>.md  (Claude Code subagent syntax)
---
name: example-agent
description: One line on when the orchestrator should use this agent.
tools: Read, Grep, Glob, Bash, Write
model: sonnet
---
What this agent reads, what it does, and which file it writes.

factory/board.json
{ "project": { "state": "building", "name": "budgeteer", "mode": "auto" },
  "inbox": [ { "id": "0007", "idea": "export to CSV", "status": "grilling" } ],
  "jobs": [
    { "id": "0004-budget-categories", "branch": "factory/0004-budget-categories",
      "stage": "review", "round": 2, "ui": true, "depends": ["0003-scaffold"],
      "builderAgentId": "a1b2c3", "app": { "pid": 4242, "port": 5174 },
      "reviews": { "security": "CHANGES", "code": "PASS", "ux": "PASS", "ui": "pending" } },
    { "id": "0005-recurring", "stage": "blocked", "blockedBy": ["0004-budget-categories"] },
    { "id": "0002-auth", "stage": "needs-human", "pr": 12,
      "reason": "High-risk: adds a database" } ] }

Stages: queued, blocked, spec, build, review, approve, merged, needs-human.

## Rules
- Agents get context from files, not the conversation, and write only their own file.
  Every agent reads factory/project.md.
- Each review starts with VERDICT: PASS or CHANGES.
- Job IDs are a 4-digit number plus a short name (0004-budget-categories), numbered
  in the order work enters the inbox.
- Every job branch gets its own git worktree at ../<repo>.worktrees/<job-id>, outside
  the repo so tools, tests, and module lookup don't wander into it, branched from
  up-to-date main. The builder works, commits, and tests there against
  the spec's acceptance criteria; reviewers read the code there. Job files (spec,
  build, reviews, decision) stay in the main checkout's factory/jobs/<job-id>/.
  This keeps the factory ready to run several jobs at once.
- Run one job at a time for now (max-parallel: 1, set in project.md). Raising it must
  need no other change, so the app's run command takes a PORT per job.
- WAIT FOR ALL: a round is done only when every expected reviewer's file (2 or 4, from
  spec.md's ui flag) exists in the round folder. Never resume the builder mid-round.
- Spawn one builder per job, store its agent ID in board.json, and resume that same
  builder with SendMessage for each new round, pointing it at the round folder. If
  it's gone (e.g. after a restart), spawn a fresh one that reads the job folder.
- The orchestrator writes only board.json, backlog.md, failure.md, and rework-N.md.
  Every other file belongs to exactly one agent.
- Build agents run in the background so the orchestrator stays free for grills.

## Commands
/factory                         start: setup check, server, dashboard, grills only;
                                 builds nothing until told
/factory next                    run the first ready backlog item, then stop
/factory auto                    keep picking up ready items until the backlog is empty,
                                 then wait for new ones (the hands-off mode)
/factory new "<idea>"            same as the dashboard's Add work box

Modes can be switched at any time in a running session (e.g. /factory auto, or
/factory next to finish the current job and then stop). Switching never interrupts
a job in progress.
/factory approve <job-id>        merge a needs-human job's open PR
/factory rework <job-id> <note>  for a needs-human job: write the note to rework-N.md,
                                 reset the round count, and run builder → all
                                 reviewers → approver again, reusing any open PR

## Dashboard
One self-contained HTML file served by factory/server.mjs (Node, no dependencies).
- A banner shows the project state, the current mode (idle, next, auto), and the
  recommended next step.
- An "Add work" box sends an idea to the inbox; the open grill links to its tab.
- Jobs are cards moving across the loop's stages. Each review round shows as a row of
  reviewer chips that fill in as verdicts land. Blocked cards say what they wait on.
  needs-human cards stand out and link to their PR.
- Features from the same spec are grouped. Click a card to read its markdown files.
- Clean and minimal.

## Done when

- The factory files above exist, and server.mjs and the dashboard are tested (serving
  board.json and job files, POST /inbox, cards render each stage, banner states).
- Running /factory in this repo opens the dashboard showing "Set the direction", and
  the human can start the direction grill from it.
- Building the factory pushes nothing to GitHub. The first pushes come from real use:
  project files after the direction grill, and PRs when a job reaches the approver.
