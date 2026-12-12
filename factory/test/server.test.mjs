// node --test factory/test/
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import http from 'node:http';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import {
  parseBacklog, readyItems, patchBoard, readBoard, nextNumber, addInbox, listInbox, repoStatus,
  roundStatus, uiFlag, parseRun, fillPort, createServer, watchInbox, appStart, appStop, listJobFiles,
} from '../server.mjs';

const SERVER = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'server.mjs');

// A throwaway repo root with a factory/ folder; returns { root, dir }.
function sandbox(files = {}) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'factory-test-'));
  const dir = path.join(root, 'factory');
  fs.mkdirSync(dir);
  for (const [rel, text] of Object.entries(files)) {
    const f = path.join(root, rel);
    fs.mkdirSync(path.dirname(f), { recursive: true });
    fs.writeFileSync(f, text);
  }
  return { root, dir };
}

const BACKLOG = `# Backlog
- [x] 0003-scaffold
- [ ] 0004-budget-categories  depends: 0003  spec: specs/budgeteer.md
- [ ] 0005-recurring  depends: 0004, 0003  spec: specs/budgeteer.md
- [ ] 0006-export-csv
not a backlog line
`;

test('parseBacklog reads ids, done, depends and spec', () => {
  const items = parseBacklog(BACKLOG);
  assert.equal(items.length, 4);
  assert.deepEqual(items[0], { id: '0003-scaffold', done: true, depends: [], spec: null });
  assert.deepEqual(items[1], { id: '0004-budget-categories', done: false, depends: ['0003'], spec: 'specs/budgeteer.md' });
  assert.deepEqual(items[2].depends, ['0004', '0003']);
  assert.equal(items[3].spec, null);
});

test('readyItems skips unmerged depends and jobs already in flight', () => {
  const { dir } = sandbox({ 'factory/backlog.md': BACKLOG });
  assert.deepEqual(readyItems(dir).map((i) => i.id), ['0004-budget-categories', '0006-export-csv']);
  patchBoard(dir, { jobs: [{ id: '0004-budget-categories', stage: 'build' }] });
  assert.deepEqual(readyItems(dir).map((i) => i.id), ['0006-export-csv']);
  patchBoard(dir, { jobs: [{ id: '0004-budget-categories', stage: 'merged' }] });
  assert.deepEqual(readyItems(dir).map((i) => i.id), ['0005-recurring', '0006-export-csv']);
});

test('patchBoard merges jobs by id, deletes with null and _delete', () => {
  const { dir } = sandbox();
  patchBoard(dir, { project: { mode: 'auto' }, jobs: [{ id: '0004-a', stage: 'review', reviews: { security: 'pending', code: 'pending' } }] });
  patchBoard(dir, { jobs: [{ id: '0004-a', reviews: { code: 'PASS' } }, { id: '0005-b', stage: 'queued' }] });
  let b = readBoard(dir);
  assert.equal(b.project.mode, 'auto');
  assert.deepEqual(b.jobs[0].reviews, { security: 'pending', code: 'PASS' });
  assert.equal(b.jobs[1].stage, 'queued');
  patchBoard(dir, { jobs: [{ id: '0004-a', reviews: null }, { id: '0005-b', _delete: true }] });
  b = readBoard(dir);
  assert.equal(b.jobs.length, 1);
  assert.equal('reviews' in b.jobs[0], false);
  assert.throws(() => patchBoard(dir, { jobs: [{ stage: 'x' }] }), /needs an "id"/);
});

test('readBoard returns an empty board when none exists', () => {
  const { dir } = sandbox();
  assert.deepEqual(readBoard(dir), { project: { state: '', name: '', mode: 'idle' }, inbox: [], jobs: [] });
});

test('inbox ids are 4-digit and continue after every known number', () => {
  const { dir } = sandbox({ 'factory/backlog.md': BACKLOG });
  assert.equal(nextNumber(dir), '0007');
  const a = addInbox(dir, '  export\n to CSV ');
  assert.equal(a.id, '0007');
  assert.equal(a.idea, 'export to CSV');
  const b = addInbox(dir, 'Set the direction', { kind: 'direction' });
  assert.equal(b.id, '0008');
  addInbox(dir, 'category budgets', { parent: 'specs/budgeteer.md' });
  fs.writeFileSync(path.join(dir, 'inbox', '0007-design.md'), '# design');
  const list = listInbox(dir);
  assert.deepEqual(list.map((i) => [i.id, i.kind, i.parent, i.designed]), [
    ['0007', '', '', true], ['0008', 'direction', '', false], ['0009', '', 'specs/budgeteer.md', false],
  ]);
  assert.equal(list[0].idea, 'export to CSV');
  assert.throws(() => addInbox(dir, '   '), /empty/);
  assert.throws(() => addInbox(dir, 'x', { kind: 'bogus' }), /unknown kind/);
  assert.throws(() => addInbox(dir, 'x', { parent: '../etc/passwd' }), /parent/);
});

test('repoStatus: empty repo ignores factory files, dotfiles and docs', () => {
  const { dir, root } = sandbox({
    'README.md': '# hi', LICENSE: 'MIT', '.gitignore': 'x', 'starting-prompt.md': 'notes',
    '.claude/skills/factory/SKILL.md': 'x', 'factory/server.mjs': '//', 'docs/notes.txt': 'x',
  });
  const s = repoStatus(dir, root);
  assert.equal(s.state, 'empty');
  assert.equal(s.hasCode, false);
  assert.equal(s.mode, 'idle');
});

test('repoStatus: code without project.md is unmapped (walk and git)', () => {
  const { dir, root } = sandbox({ 'src/main.go': 'package main', 'README.md': 'x' });
  assert.equal(repoStatus(dir, root).state, 'unmapped');
  execFileSync('git', ['init', '-q'], { cwd: root });
  assert.equal(repoStatus(dir, root).state, 'unmapped');
  fs.rmSync(path.join(root, 'src'), { recursive: true });
  assert.equal(repoStatus(dir, root).state, 'empty');
});

test('repoStatus: add-work, ready, building', () => {
  const { dir, root } = sandbox({ 'factory/project.md': '# p' });
  assert.equal(repoStatus(dir, root).state, 'add-work');
  fs.writeFileSync(path.join(dir, 'backlog.md'), '- [x] 0003-scaffold\n');
  assert.equal(repoStatus(dir, root).state, 'add-work');
  fs.writeFileSync(path.join(dir, 'backlog.md'), BACKLOG);
  const ready = repoStatus(dir, root);
  assert.equal(ready.state, 'ready');
  assert.deepEqual(ready.backlog, { open: 3, done: 1, ready: ['0004-budget-categories', '0006-export-csv'] });
  patchBoard(dir, { project: { mode: 'auto' }, jobs: [{ id: '0004-budget-categories', stage: 'review' }, { id: '0002-auth', stage: 'needs-human' }] });
  const building = repoStatus(dir, root);
  assert.equal(building.state, 'building');
  assert.equal(building.mode, 'auto');
  assert.deepEqual(building.needsHuman, ['0002-auth']);
});

test('roundStatus waits for every expected reviewer and reads verdicts', () => {
  const { dir } = sandbox({ 'factory/jobs/0004-a/spec.md': '# Spec\n\nui: false\n' });
  const r1 = path.join(dir, 'jobs/0004-a/round-1');
  fs.mkdirSync(r1);
  fs.writeFileSync(path.join(r1, 'review-security.md'), 'VERDICT: PASS\n\nfine');
  let s = roundStatus(dir, '0004-a', 1);
  assert.equal(s.done, false);
  assert.deepEqual(s.expected, ['security', 'code']);
  assert.deepEqual(s.missing, ['code']);
  fs.writeFileSync(path.join(r1, 'review-code.md'), '\n**VERDICT: CHANGES**\n- fix x');
  s = roundStatus(dir, '0004-a', 1);
  assert.equal(s.done, true);
  assert.equal(s.allPass, false);
  assert.deepEqual(s.verdicts, { security: 'PASS', code: 'CHANGES' });

  fs.writeFileSync(path.join(dir, 'jobs/0004-a/spec.md'), '---\nui: true\n---\n');
  s = roundStatus(dir, '0004-a', 1);
  assert.deepEqual(s.expected, ['security', 'code', 'ux', 'ui']);
  assert.equal(s.done, false);
  fs.writeFileSync(path.join(r1, 'review-ux.md'), 'Looks good');
  fs.writeFileSync(path.join(r1, 'review-ui.md'), 'VERDICT: PASS');
  s = roundStatus(dir, '0004-a', 1);
  assert.equal(s.done, true);
  assert.deepEqual(s.invalid, ['ux']);
  assert.equal(s.allPass, false);

  fs.writeFileSync(path.join(dir, 'jobs/0004-a/spec.md'), 'no flag');
  assert.match(roundStatus(dir, '0004-a', 1).error, /ui: true\|false/);
  assert.equal(uiFlag('UI: True'), true);
});

test('parseRun reads the Run section of build.md', () => {
  const build = '# Build\n\nstuff\n\n## Run\n\ncommand: `npm run dev -- --port $PORT`\nurl: http://localhost:$PORT/\n\n## Notes\nurl: nope\n';
  assert.deepEqual(parseRun(build), { command: 'npm run dev -- --port $PORT', url: 'http://localhost:$PORT/' });
  assert.equal(parseRun('# no run'), null);
  assert.equal(fillPort('a $PORT b ${PORT} c {PORT}', 5174), 'a 5174 b 5174 c 5174');
});

// ---------- HTTP ----------

async function withServer(dir, fn, events = []) {
  const server = createServer({ dir, onEvent: (e) => events.push(e) });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const port = server.address().port;
  try { await fn(port, events); } finally { server.close(); }
}

function request(port, method, route, { body, headers = {} } = {}) {
  return new Promise((resolve, reject) => {
    const req = http.request({ host: '127.0.0.1', port, method, path: route, headers: { host: `localhost:${port}`, ...headers } }, (res) => {
      const chunks = [];
      res.on('data', (c) => chunks.push(c));
      res.on('end', () => {
        const text = Buffer.concat(chunks).toString('utf8');
        let json; try { json = JSON.parse(text); } catch {}
        resolve({ status: res.statusCode, type: res.headers['content-type'], text, json });
      });
    });
    req.on('error', reject);
    if (body !== undefined) req.end(typeof body === 'string' ? body : JSON.stringify(body)); else req.end();
  });
}

test('server serves the dashboard, board, status, backlog and inbox', async () => {
  const { dir } = sandbox({ 'factory/backlog.md': BACKLOG });
  patchBoard(dir, { project: { name: 'budgeteer', mode: 'auto' }, jobs: [{ id: '0004-budget-categories', stage: 'review' }] });
  await withServer(dir, async (port) => {
    const home = await request(port, 'GET', '/');
    assert.equal(home.status, 200);
    assert.match(home.type, /text\/html/);
    assert.match(home.text, /<title>Factory<\/title>/);
    const board = await request(port, 'GET', '/board.json');
    assert.equal(board.json.project.name, 'budgeteer');
    assert.equal(board.json.jobs[0].stage, 'review');
    const status = await request(port, 'GET', '/status');
    assert.equal(status.json.state, 'empty');
    const backlog = await request(port, 'GET', '/backlog');
    assert.equal(backlog.json.length, 4);
    const inbox = await request(port, 'GET', '/inbox');
    assert.deepEqual(inbox.json, []);
  });
});

test('server lists and serves job files and blocks traversal', async () => {
  const { dir } = sandbox({
    'factory/jobs/0004-a/feature.md': '# Feature', 'factory/jobs/0004-a/spec.md': 'ui: true',
    'factory/jobs/0004-a/round-1/review-code.md': 'VERDICT: PASS', 'factory/jobs/0004-a/round-1/shot.png': 'png',
    'factory/jobs/0004-a/secret.json': '{}', 'factory/specs/budgeteer.md': '# Spec', 'factory/project.md': '# Project',
  });
  assert.deepEqual(listJobFiles(dir, '0004-a'), ['feature.md', 'round-1/review-code.md', 'round-1/shot.png', 'spec.md']);
  await withServer(dir, async (port) => {
    const list = await request(port, 'GET', '/jobs/0004-a');
    assert.deepEqual(list.json, ['feature.md', 'round-1/review-code.md', 'round-1/shot.png', 'spec.md']);
    const f = await request(port, 'GET', '/jobs/0004-a/round-1/review-code.md');
    assert.equal(f.status, 200);
    assert.match(f.type, /text\/markdown/);
    assert.equal(f.text, 'VERDICT: PASS');
    assert.equal((await request(port, 'GET', '/jobs/0004-a/secret.json')).status, 404);
    assert.equal((await request(port, 'GET', '/jobs/0004-a/%2e%2e%2f%2e%2e%2fproject.md')).status, 404);
    assert.equal((await request(port, 'GET', '/jobs/0004-a/..%2f..%2fbacklog.md')).status, 404);
    assert.equal((await request(port, 'GET', '/jobs/9999-none')).status, 404);
    assert.equal((await request(port, 'GET', '/specs/budgeteer.md')).text, '# Spec');
    assert.equal((await request(port, 'GET', '/project.md')).text, '# Project');
  });
});

test('POST /inbox saves the idea as factory/inbox/<nnnn>.md', async () => {
  const { dir } = sandbox();
  await withServer(dir, async (port) => {
    const r = await request(port, 'POST', '/inbox', { body: { idea: 'export to CSV' }, headers: { 'content-type': 'application/json' } });
    assert.equal(r.status, 201);
    assert.equal(r.json.id, '0001');
    assert.match(fs.readFileSync(path.join(dir, 'inbox', '0001.md'), 'utf8'), /^---\nid: 0001\ncreated: .+\n---\nexport to CSV\n$/);
    const d = await request(port, 'POST', '/inbox', { body: { idea: 'Set the direction', kind: 'direction' } });
    assert.equal(d.json.kind, 'direction');
    assert.match(fs.readFileSync(path.join(dir, 'inbox', '0002.md'), 'utf8'), /kind: direction/);
    assert.equal((await request(port, 'POST', '/inbox', { body: { idea: '' } })).status, 400);
    assert.equal((await request(port, 'POST', '/inbox', { body: 'not json' })).status, 400);
    assert.equal((await request(port, 'POST', '/inbox', { body: { idea: 'x'.repeat(70000) } })).status, 413);
  });
});

test('server refuses foreign hosts and origins', async () => {
  const { dir } = sandbox();
  await withServer(dir, async (port) => {
    assert.equal((await request(port, 'GET', '/board.json', { headers: { host: 'evil.example:80' } })).status, 403);
    const cross = await request(port, 'POST', '/inbox', { body: { idea: 'x' }, headers: { origin: 'http://evil.example' } });
    assert.equal(cross.status, 403);
    assert.equal(fs.existsSync(path.join(dir, 'inbox')), false);
    const same = await request(port, 'POST', '/inbox', { body: { idea: 'x' }, headers: { origin: `http://localhost:${port}` } });
    assert.equal(same.status, 201);
  });
});

test('POST /command emits a command event for the orchestrator', async () => {
  const { dir } = sandbox();
  await withServer(dir, async (port, events) => {
    assert.equal((await request(port, 'POST', '/command', { body: { command: 'auto' } })).status, 202);
    assert.equal((await request(port, 'POST', '/command', { body: { command: 'rm -rf' } })).status, 400);
    assert.equal(events.length, 1);
    assert.equal(events[0].type, 'command');
    assert.equal(events[0].command, 'auto');
  });
});

test('watchInbox reports waiting ideas at start and new ones as they land', async () => {
  const { dir } = sandbox();
  addInbox(dir, 'old idea');
  addInbox(dir, 'grilled idea');
  fs.writeFileSync(path.join(dir, 'inbox', '0002-design.md'), '# d');
  const events = [];
  const stop = watchInbox(dir, (e) => events.push(e), 50);
  assert.deepEqual(events.map((e) => e.id), ['0001']);
  addInbox(dir, 'new idea');
  await new Promise((r) => setTimeout(r, 150));
  stop();
  assert.deepEqual(events.map((e) => [e.type, e.id, e.idea]), [['inbox', '0001', 'old idea'], ['inbox', '0003', 'new idea']]);
});

test('app start runs the Run command with a PORT and app stop kills it', async () => {
  const { dir, root } = sandbox();
  const wt = fs.mkdtempSync(path.join(os.tmpdir(), 'factory-wt-'));
  fs.writeFileSync(path.join(wt, 'app.mjs'), "import http from 'node:http'; http.createServer((q, s) => s.end('hi')).listen(+process.env.PORT);");
  fs.mkdirSync(path.join(dir, 'jobs/0004-a'), { recursive: true });
  fs.writeFileSync(path.join(dir, 'jobs/0004-a/build.md'), `# Build\n\n## Run\ncommand: ${process.execPath} app.mjs\nurl: http://127.0.0.1:$PORT/\n`);
  patchBoard(dir, { jobs: [{ id: '0004-a', stage: 'review', worktree: wt }] });
  const r = await appStart(dir, '0004-a', { root, timeoutMs: 10_000 });
  assert.equal(r.ok, true, JSON.stringify(r));
  assert.ok(r.port > 0);
  assert.deepEqual(readBoard(dir).jobs[0].app, { pid: r.pid, port: r.port, url: `http://127.0.0.1:${r.port}/` });
  const stopped = await appStop(dir, '0004-a');
  assert.equal(stopped.stopped, r.pid);
  assert.equal(readBoard(dir).jobs[0].app, undefined);
  assert.throws(() => process.kill(r.pid, 0));
});

test('app start fails clearly when the app exits or has no Run section', async () => {
  const { dir, root } = sandbox();
  const wt = fs.mkdtempSync(path.join(os.tmpdir(), 'factory-wt-'));
  fs.mkdirSync(path.join(dir, 'jobs/0004-a'), { recursive: true });
  patchBoard(dir, { jobs: [{ id: '0004-a', worktree: wt }] });
  assert.match((await appStart(dir, '0004-a', { root })).error, /no "## Run" section/);
  fs.writeFileSync(path.join(dir, 'jobs/0004-a/build.md'), '## Run\ncommand: echo boom; exit 1\nurl: http://127.0.0.1:$PORT/\n');
  const r = await appStart(dir, '0004-a', { root, timeoutMs: 5000 });
  assert.equal(r.ok, false);
  assert.match(r.error, /exited/);
  assert.match(r.log, /boom/);
  fs.writeFileSync(path.join(dir, 'jobs/0004-a/build.md'), '## Run\ncommand: none\n');
  assert.deepEqual(await appStart(dir, '0004-a', { root }), { ok: true, none: true });
});

// ---------- CLI ----------

const cli = (dir, args, input) => execFileSync(process.execPath, [SERVER, ...args], { env: { ...process.env, FACTORY_DIR: dir }, input, encoding: 'utf8' });

test('CLI: board, ready, next-id, inbox, round, status', () => {
  const { dir } = sandbox({ 'factory/backlog.md': BACKLOG, 'factory/jobs/0004-budget-categories/spec.md': 'ui: false' });
  const out = JSON.parse(cli(dir, ['board'], JSON.stringify({ project: { mode: 'next' }, jobs: [{ id: '0004-budget-categories', stage: 'review' }] })));
  assert.deepEqual(out, { ok: true, mode: 'next', jobs: ['0004-budget-categories:review'], inbox: 0 });
  assert.deepEqual(cli(dir, ['ready']).trim().split('\n').map((l) => JSON.parse(l).id), ['0006-export-csv']);
  assert.equal(cli(dir, ['next-id']).trim(), '0007');
  assert.equal(JSON.parse(cli(dir, ['inbox', 'add', 'dark', 'mode', '--kind', 'feature'])).idea, 'add dark mode');

  const r1 = path.join(dir, 'jobs/0004-budget-categories/round-1');
  fs.mkdirSync(r1);
  fs.writeFileSync(path.join(r1, 'review-security.md'), 'VERDICT: CHANGES');
  fs.writeFileSync(path.join(r1, 'review-code.md'), 'VERDICT: PASS');
  const round = JSON.parse(cli(dir, ['round', '0004-budget-categories', '1']));
  assert.equal(round.done, true);
  const job = readBoard(dir).jobs[0];
  assert.deepEqual(job.reviews, { security: 'CHANGES', code: 'PASS' });
  assert.deepEqual(job.rounds, [{ security: 'CHANGES', code: 'PASS' }]);
  assert.equal(job.round, 1);
  assert.equal(JSON.parse(cli(dir, ['status'])).state, 'empty');
});
