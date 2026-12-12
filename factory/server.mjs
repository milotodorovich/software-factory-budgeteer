#!/usr/bin/env node
// factory/server.mjs — the factory's only program. Plain Node 20+, no dependencies.
//
//   node factory/server.mjs serve [--port N] [--open]   dashboard + API; prints one JSON line per event
//   node factory/server.mjs status                      where the project stands (banner state)
//   node factory/server.mjs board  < patch.json         merge a patch into board.json (orchestrator only)
//   node factory/server.mjs ready                       ready backlog items, one JSON line each
//   node factory/server.mjs inbox "<idea>" [--kind K] [--parent specs/x.md]   add an idea to the inbox
//   node factory/server.mjs next-id                     next free 4-digit number
//   node factory/server.mjs round <job-id> <n>          check a review round; records verdicts in board.json
//   node factory/server.mjs app start|stop <job-id>     run / stop the job's app for reviewers
//
// `serve` never writes board.json; the orchestrator is its only writer (through `board`, `round`, `app`).

import http from 'node:http';
import net from 'node:net';
import fs from 'node:fs';
import path from 'node:path';
import { spawn, execFileSync } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
export const STAGES = ['queued', 'blocked', 'spec', 'build', 'review', 'approve', 'merged', 'needs-human'];
const ACTIVE = new Set(['spec', 'build', 'review', 'approve', 'needs-human', 'merged']);

// ---------- files ----------

const p = (dir, ...parts) => path.join(dir, ...parts);
const read = (file, fallback = null) => { try { return fs.readFileSync(file, 'utf8'); } catch { return fallback; } };
const num = (id) => String(id).slice(0, 4);
const isObj = (v) => v && typeof v === 'object' && !Array.isArray(v);

function writeAtomic(file, text) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const tmp = `${file}.${process.pid}.tmp`;
  fs.writeFileSync(tmp, text);
  fs.renameSync(tmp, file);
}

export function emptyBoard() {
  return { project: { state: '', name: '', mode: 'idle' }, inbox: [], jobs: [] };
}

export function readBoard(dir) {
  const text = read(p(dir, 'board.json'));
  if (!text) return emptyBoard();
  const board = JSON.parse(text);
  return { ...emptyBoard(), ...board, project: { ...emptyBoard().project, ...board.project } };
}

// Patch rules: null deletes a key; `jobs` and `inbox` are keyed by id (unknown id appends,
// `"_delete": true` removes); other objects merge recursively; anything else is replaced.
export function mergePatch(target, patch) {
  for (const [k, v] of Object.entries(patch)) {
    if (v === null) delete target[k];
    else if ((k === 'jobs' || k === 'inbox') && Array.isArray(v)) target[k] = mergeById(target[k] || [], v);
    else if (isObj(v) && isObj(target[k])) mergePatch(target[k], v);
    else target[k] = isObj(v) ? mergePatch({}, v) : v;
  }
  return target;
}

function mergeById(list, items) {
  for (const item of items) {
    if (!item || !item.id) throw new Error('every jobs/inbox entry in a patch needs an "id"');
    const i = list.findIndex((x) => x.id === item.id);
    if (item._delete) { if (i >= 0) list.splice(i, 1); continue; }
    if (i >= 0) mergePatch(list[i], item);
    else list.push(mergePatch({}, item));
  }
  return list;
}

export function patchBoard(dir, patch) {
  const board = mergePatch(readBoard(dir), patch);
  writeAtomic(p(dir, 'board.json'), JSON.stringify(board, null, 2) + '\n');
  return board;
}

// ---------- backlog ----------

// "- [ ] 0004-budget-categories  depends: 0003, 0002  spec: specs/budgeteer.md"
export function parseBacklog(text) {
  const items = [];
  for (const line of (text || '').split('\n')) {
    const m = line.match(/^\s*-\s*\[( |x|X)\]\s+(\d{4}[\w.-]*)(.*)$/);
    if (!m) continue;
    const rest = m[3];
    const dep = rest.match(/depends:\s*([\d\w ,.-]+?)(?=\s+\w+:|\s*$)/);
    const spec = rest.match(/spec:\s*(\S+)/);
    items.push({
      id: m[2],
      done: m[1] !== ' ',
      depends: dep ? dep[1].split(/[\s,]+/).filter(Boolean) : [],
      spec: spec ? spec[1] : null,
    });
  }
  return items;
}

export function readBacklog(dir) { return parseBacklog(read(p(dir, 'backlog.md'), '')); }

// An item is ready when it is open, not already in flight, and every dependency is merged.
export function readyItems(dir) {
  const board = readBoard(dir);
  const items = readBacklog(dir);
  const merged = new Set([
    ...items.filter((i) => i.done).map((i) => num(i.id)),
    ...board.jobs.filter((j) => j.stage === 'merged').map((j) => num(j.id)),
  ]);
  const inFlight = new Set(board.jobs.filter((j) => ACTIVE.has(j.stage)).map((j) => num(j.id)));
  return items
    .filter((i) => !i.done && !inFlight.has(num(i.id)))
    .map((i) => ({ ...i, blockedBy: i.depends.filter((d) => !merged.has(num(d))) }))
    .filter((i) => i.blockedBy.length === 0);
}

// ---------- inbox and ids ----------

export function nextNumber(dir) {
  const nums = [];
  for (const f of safeList(p(dir, 'inbox'))) if (/^\d{4}/.test(f)) nums.push(+num(f));
  for (const f of safeList(p(dir, 'jobs'))) if (/^\d{4}/.test(f)) nums.push(+num(f));
  for (const i of readBacklog(dir)) nums.push(+num(i.id));
  const board = readBoard(dir);
  for (const x of [...board.jobs, ...board.inbox]) if (/^\d{4}/.test(x.id)) nums.push(+num(x.id));
  return String(Math.max(0, ...nums) + 1).padStart(4, '0');
}

const safeList = (d) => { try { return fs.readdirSync(d); } catch { return []; } };
const oneLine = (s) => String(s || '').replace(/\s+/g, ' ').trim();

export function addInbox(dir, idea, { kind = '', parent = '' } = {}) {
  idea = oneLine(idea);
  if (!idea) throw new Error('idea is empty');
  if (idea.length > 500) throw new Error('idea is longer than 500 characters');
  if (kind && !['direction', 'big', 'feature'].includes(kind)) throw new Error(`unknown kind: ${kind}`);
  if (parent && !/^specs\/[\w.-]+\.md$/.test(parent)) throw new Error('parent must look like specs/<slug>.md');
  fs.mkdirSync(p(dir, 'inbox'), { recursive: true });
  for (let tries = 0; tries < 20; tries++) {
    const id = nextNumber(dir);
    const head = [`id: ${id}`, `created: ${new Date().toISOString()}`];
    if (kind) head.push(`kind: ${kind}`);
    if (parent) head.push(`parent: ${parent}`);
    try {
      fs.writeFileSync(p(dir, 'inbox', `${id}.md`), `---\n${head.join('\n')}\n---\n${idea}\n`, { flag: 'wx' });
      return { id, idea, kind, parent };
    } catch (e) { if (e.code !== 'EEXIST') throw e; }
  }
  throw new Error('could not allocate an inbox id');
}

export function listInbox(dir) {
  const files = safeList(p(dir, 'inbox'));
  return files.filter((f) => /^\d{4}\.md$/.test(f)).sort().map((f) => {
    const id = num(f);
    const text = read(p(dir, 'inbox', f), '');
    const m = text.match(/^---\n([\s\S]*?)\n---\n?([\s\S]*)$/);
    const meta = Object.fromEntries((m ? m[1] : '').split('\n').map((l) => l.split(/:\s*/)).filter((kv) => kv[0] && kv.length > 1).map(([k, ...v]) => [k.trim(), v.join(':').trim()]));
    return { id, idea: oneLine(m ? m[2] : text), kind: meta.kind || '', parent: meta.parent || '', designed: files.includes(`${id}-design.md`) };
  });
}

// ---------- where does the project stand? ----------

// "Code" ignores the factory's own files, dotfiles, and docs/boilerplate.
const NOT_CODE = [/^\./, /(^|\/)\./, /^factory\//, /^node_modules\//, /^(readme|license|licence|changelog|contributing|code_of_conduct|security|authors|notice)(\.|$)/i, /\.(md|markdown|txt|rst)$/i];

export function hasCode(root) {
  let files;
  try {
    files = execFileSync('git', ['ls-files', '--cached', '--others', '--exclude-standard'], { cwd: root, encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).split('\n');
  } catch {
    files = walk(root, '');
  }
  return files.some((f) => f && !NOT_CODE.some((re) => re.test(f)));
}

function walk(root, rel) {
  const out = [];
  for (const e of safeList(p(root, rel))) {
    if (e.startsWith('.') || e === 'node_modules' || (rel === '' && e === 'factory')) continue;
    const r = rel ? `${rel}/${e}` : e;
    try { fs.statSync(p(root, r)).isDirectory() ? out.push(...walk(root, r)) : out.push(r); } catch {}
  }
  return out;
}

export function repoStatus(dir, root = path.dirname(dir)) {
  const board = readBoard(dir);
  const backlog = readBacklog(dir);
  const ready = readyItems(dir);
  const project = fs.existsSync(p(dir, 'project.md'));
  const code = project ? null : hasCode(root);
  const inFlight = board.jobs.filter((j) => ['spec', 'build', 'review', 'approve'].includes(j.stage));
  let state;
  if (!project) state = code ? 'unmapped' : 'empty';
  else if (inFlight.length) state = 'building';
  else if (ready.length) state = 'ready';
  else state = 'add-work';
  return {
    state, mode: board.project.mode || 'idle', name: board.project.name || path.basename(root),
    hasProject: project, hasCode: code,
    backlog: { open: backlog.filter((i) => !i.done).length, done: backlog.filter((i) => i.done).length, ready: ready.map((i) => i.id) },
    needsHuman: board.jobs.filter((j) => j.stage === 'needs-human').map((j) => j.id),
  };
}

// ---------- review rounds ----------

export function uiFlag(specText) {
  const m = (specText || '').match(/^\s*ui:\s*(true|false)\b/mi);
  return m ? m[1].toLowerCase() === 'true' : null;
}

export function roundStatus(dir, jobId, round) {
  const job = p(dir, 'jobs', jobId);
  const ui = uiFlag(read(p(job, 'spec.md')));
  if (ui === null) return { done: false, error: 'spec.md has no "ui: true|false" line' };
  const expected = ui ? ['security', 'code', 'ux', 'ui'] : ['security', 'code'];
  const verdicts = {}; const missing = []; const invalid = [];
  for (const r of expected) {
    const text = read(p(job, `round-${round}`, `review-${r}.md`));
    if (text === null) { missing.push(r); verdicts[r] = 'pending'; continue; }
    const first = text.split('\n').find((l) => l.trim()) || '';
    const m = first.match(/^\s*\**\s*VERDICT:\s*\**\s*(PASS|CHANGES)\b/i);
    if (m) verdicts[r] = m[1].toUpperCase(); else { invalid.push(r); verdicts[r] = 'invalid'; }
  }
  const done = missing.length === 0;
  return { done, ui, expected, verdicts, missing, invalid, allPass: done && expected.every((r) => verdicts[r] === 'PASS') };
}

// ---------- the job's app ----------

// build.md ends with:  ## Run \n command: <shell command using $PORT> \n url: http://localhost:$PORT/
export function parseRun(buildText) {
  const sec = (buildText || '').split(/^##\s+Run\b.*$/m)[1];
  if (sec === undefined) return null;
  const body = sec.split(/^##\s/m)[0];
  const field = (k) => { const m = body.match(new RegExp(`^\\s*[-*]?\\s*\`?${k}\`?:\\s*\`?(.+?)\`?\\s*$`, 'mi')); return m ? m[1].trim() : ''; };
  return { command: field('command'), url: field('url') };
}

export const fillPort = (s, port) => s.replace(/\$\{PORT\}|\$PORT\b|\{PORT\}/g, String(port));

export function worktreeFor(root, jobId) {
  return path.resolve(root, '..', `${path.basename(root)}.worktrees`, jobId);
}

function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer().once('error', reject).listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => resolve(port)); });
  });
}

const alive = (pid) => { try { process.kill(pid, 0); return true; } catch { return false; } };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

export async function appStart(dir, jobId, { root = path.dirname(dir), timeoutMs = 90_000 } = {}) {
  const board = readBoard(dir);
  const job = board.jobs.find((j) => j.id === jobId) || {};
  const run = parseRun(read(p(dir, 'jobs', jobId, 'build.md')));
  if (!run || !run.command) return { ok: false, error: 'build.md has no "## Run" section with a command: line' };
  if (/^none$/i.test(run.command)) return { ok: true, none: true };
  const cwd = job.worktree || worktreeFor(root, jobId);
  if (!fs.existsSync(cwd)) return { ok: false, error: `worktree not found: ${cwd}` };
  if (job.app && job.app.pid && alive(job.app.pid)) await appStop(dir, jobId);
  const port = await freePort();
  const logFile = p(dir, 'jobs', jobId, 'app.log');
  const log = fs.openSync(logFile, 'w');
  const child = spawn('sh', ['-c', fillPort(run.command, port)], { cwd, env: { ...process.env, PORT: String(port) }, detached: true, stdio: ['ignore', log, log] });
  child.unref();
  fs.closeSync(log);
  let exited = false; child.on('exit', () => { exited = true; });
  const url = run.url ? fillPort(run.url, port) : '';
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    if (exited) break;
    if (url ? await answers(url) : (await sleep(3000), !exited)) {
      const app = { pid: child.pid, port, url };
      patchBoard(dir, { jobs: [{ id: jobId, app }] });
      return { ok: true, ...app };
    }
    await sleep(500);
  }
  killGroup(child.pid);
  const tail = (read(logFile, '') || '').split('\n').slice(-20).join('\n');
  return { ok: false, error: exited ? 'the app exited before it answered' : `no answer from ${url} within ${timeoutMs / 1000}s`, log: tail };
}

function answers(url) {
  return new Promise((resolve) => {
    const req = http.get(url, (res) => { res.resume(); resolve(true); });
    req.on('error', () => resolve(false));
    req.setTimeout(2000, () => { req.destroy(); resolve(false); });
  });
}

function killGroup(pid, sig = 'SIGTERM') {
  try { process.kill(-pid, sig); } catch { try { process.kill(pid, sig); } catch {} }
}

export async function appStop(dir, jobId) {
  const job = readBoard(dir).jobs.find((j) => j.id === jobId);
  const pid = job && job.app && job.app.pid;
  if (pid) {
    killGroup(pid);
    for (let i = 0; i < 20 && alive(pid); i++) await sleep(150);
    if (alive(pid)) killGroup(pid, 'SIGKILL');
  }
  if (job) patchBoard(dir, { jobs: [{ id: jobId, app: null }] });
  return { ok: true, stopped: pid || null };
}

// ---------- HTTP ----------

const TYPES = { '.md': 'text/markdown; charset=utf-8', '.png': 'image/png', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.log': 'text/plain; charset=utf-8', '.txt': 'text/plain; charset=utf-8' };
const ID_RE = /^\d{4}[\w-]*$/;

export function listJobFiles(dir, jobId) {
  const base = p(dir, 'jobs', jobId);
  const out = [];
  const visit = (rel) => {
    for (const e of safeList(p(base, rel)).sort()) {
      const r = rel ? `${rel}/${e}` : e;
      const full = p(base, r);
      if (fs.statSync(full).isDirectory()) visit(r);
      else if (TYPES[path.extname(e).toLowerCase()]) out.push(r);
    }
  };
  visit('');
  return out;
}

// Resolve a request path to a file inside `base`, or null.
function inside(base, rel) {
  const full = path.resolve(base, rel);
  return full.startsWith(base + path.sep) ? full : null;
}

export function createServer({ dir, root = path.dirname(dir), onEvent = (e) => console.log(JSON.stringify(e)) }) {
  const server = http.createServer(async (req, res) => {
    const send = (code, body, type = 'application/json; charset=utf-8') => {
      res.writeHead(code, { 'content-type': type, 'cache-control': 'no-store', 'x-content-type-options': 'nosniff' });
      res.end(typeof body === 'string' || Buffer.isBuffer(body) ? body : JSON.stringify(body));
    };
    // Only answer to our own loopback name (blocks DNS rebinding); POSTs must come from our page or a local client.
    const port = server.address().port;
    const host = String(req.headers.host || '').toLowerCase();
    if (![`127.0.0.1:${port}`, `localhost:${port}`, `[::1]:${port}`].includes(host)) return send(403, { error: 'forbidden host' });
    if (req.method === 'POST' && req.headers.origin && req.headers.origin !== `http://${host}`) return send(403, { error: 'forbidden origin' });

    const url = new URL(req.url, `http://${host}`);
    const route = decodeURIComponent(url.pathname);
    try {
      if (req.method === 'GET' && (route === '/' || route === '/index.html')) return send(200, read(p(HERE, 'dashboard.html'), ''), 'text/html; charset=utf-8');
      if (req.method === 'GET' && route === '/board.json') return send(200, readBoard(dir));
      if (req.method === 'GET' && route === '/status') return send(200, repoStatus(dir, root));
      if (req.method === 'GET' && route === '/backlog') return send(200, readBacklog(dir));
      if (req.method === 'GET' && route === '/inbox') return send(200, listInbox(dir));
      if (req.method === 'GET' && route === '/project.md') {
        const t = read(p(dir, 'project.md')); return t === null ? send(404, { error: 'not found' }) : send(200, t, TYPES['.md']);
      }
      let m;
      if (req.method === 'GET' && (m = route.match(/^\/specs\/([\w.-]+\.md)$/))) {
        const t = read(p(dir, 'specs', m[1])); return t === null ? send(404, { error: 'not found' }) : send(200, t, TYPES['.md']);
      }
      if (req.method === 'GET' && (m = route.match(/^\/jobs\/([^/]+)\/?$/)) && ID_RE.test(m[1])) {
        if (!fs.existsSync(p(dir, 'jobs', m[1]))) return send(404, { error: 'no such job' });
        return send(200, listJobFiles(dir, m[1]));
      }
      if (req.method === 'GET' && (m = route.match(/^\/jobs\/([^/]+)\/(.+)$/)) && ID_RE.test(m[1])) {
        const base = p(dir, 'jobs', m[1]);
        const full = inside(base, m[2]);
        const type = full && TYPES[path.extname(full).toLowerCase()];
        if (!type || !fs.existsSync(full) || !fs.statSync(full).isFile()) return send(404, { error: 'not found' });
        return send(200, fs.readFileSync(full), type);
      }
      if (req.method === 'POST' && route === '/inbox') {
        const body = await readJson(req);
        const kind = body.kind === 'direction' ? 'direction' : '';
        const item = addInbox(dir, body.idea, { kind });
        return send(201, item);
      }
      if (req.method === 'POST' && route === '/command') {
        const body = await readJson(req);
        if (!['next', 'auto', 'idle'].includes(body.command)) return send(400, { error: 'command must be next, auto, or idle' });
        onEvent({ type: 'command', command: body.command, at: new Date().toISOString() });
        return send(202, { ok: true });
      }
      return send(404, { error: 'not found' });
    } catch (e) {
      return send(e.status || 400, { error: e.message });
    }
  });
  return server;
}

function readJson(req) {
  return new Promise((resolve, reject) => {
    let size = 0; const chunks = [];
    req.on('data', (c) => { size += c.length; if (size <= 64 * 1024) chunks.push(c); });
    req.on('end', () => {
      if (size > 64 * 1024) return reject(Object.assign(new Error('body too large'), { status: 413 }));
      try { resolve(JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}')); } catch { reject(new Error('body must be JSON')); }
    });
    req.on('error', reject);
  });
}

// Prints one line per inbox item that has no design doc yet: all of them at startup, then each new one.
export function watchInbox(dir, onEvent, everyMs = 1000) {
  const seen = new Set();
  const scan = () => {
    for (const item of listInbox(dir)) {
      if (seen.has(item.id)) continue;
      seen.add(item.id);
      if (!item.designed) onEvent({ type: 'inbox', ...item });
    }
  };
  scan();
  const timer = setInterval(scan, everyMs);
  return () => clearInterval(timer);
}

// ---------- CLI ----------

function flag(args, name, fallback = '') {
  const i = args.indexOf(name);
  if (i < 0) return fallback;
  const v = args[i + 1];
  args.splice(i, 2);
  return v;
}

async function main(argv) {
  const dir = process.env.FACTORY_DIR ? path.resolve(process.env.FACTORY_DIR) : HERE;
  const root = path.dirname(dir);
  const [cmd, ...args] = argv;
  const out = (o) => console.log(JSON.stringify(o));

  if (cmd === 'serve') {
    const open = args.includes('--open');
    let port = +flag(args, '--port', '4600');
    const server = createServer({ dir, root });
    for (let tries = 0; ; tries++) {
      try { await new Promise((ok, bad) => server.once('error', bad).listen(port, '127.0.0.1', ok)); break; }
      catch (e) { if (e.code !== 'EADDRINUSE' || tries > 20) throw e; port++; }
    }
    const url = `http://localhost:${port}/`;
    out({ type: 'ready', url, pid: process.pid });
    if (open) spawn(process.platform === 'darwin' ? 'open' : process.platform === 'win32' ? 'explorer' : 'xdg-open', [url], { stdio: 'ignore', detached: true }).on('error', () => {}).unref();
    watchInbox(dir, out);
    return;
  }
  if (cmd === 'status') return out(repoStatus(dir, root));
  if (cmd === 'ready') { for (const i of readyItems(dir)) out(i); return; }
  if (cmd === 'next-id') return console.log(nextNumber(dir));
  if (cmd === 'board') {
    const file = flag(args, '--file');
    const text = file ? fs.readFileSync(file, 'utf8') : fs.readFileSync(0, 'utf8');
    const board = patchBoard(dir, JSON.parse(text));
    return out({ ok: true, mode: board.project.mode, jobs: board.jobs.map((j) => `${j.id}:${j.stage}`), inbox: board.inbox.length });
  }
  if (cmd === 'inbox') {
    const kind = flag(args, '--kind'); const parent = flag(args, '--parent');
    return out(addInbox(dir, args.join(' '), { kind, parent }));
  }
  if (cmd === 'round') {
    const [jobId, n] = args;
    if (!jobId || !+n) throw new Error('usage: round <job-id> <n>');
    const s = roundStatus(dir, jobId, +n);
    if (!s.error) {
      const job = readBoard(dir).jobs.find((j) => j.id === jobId) || {};
      const rounds = (job.rounds || []).slice(0, +n - 1);
      rounds[+n - 1] = s.verdicts;
      patchBoard(dir, { jobs: [{ id: jobId, round: +n, ui: s.ui, reviews: s.verdicts, rounds }] });
    }
    return out(s);
  }
  if (cmd === 'app') {
    const [action, jobId] = args;
    if (!jobId) throw new Error('usage: app start|stop <job-id>');
    if (action === 'start') { const r = await appStart(dir, jobId, { root }); out(r); process.exit(r.ok ? 0 : 1); }
    if (action === 'stop') return out(await appStop(dir, jobId));
    throw new Error('usage: app start|stop <job-id>');
  }
  console.error('usage: node factory/server.mjs serve|status|board|ready|inbox|next-id|round|app  (see the header of this file)');
  process.exit(2);
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main(process.argv.slice(2)).catch((e) => { console.error(JSON.stringify({ ok: false, error: e.message })); process.exit(1); });
}
