// Runs the dashboard's pure render functions in a VM: no browser, no dependencies.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const html = fs.readFileSync(path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'dashboard.html'), 'utf8');
const script = html.match(/<script>([\s\S]*)<\/script>/)[1];
const D = vm.createContext({});
vm.runInContext(script, D);
const plain = (x) => JSON.parse(JSON.stringify(x)); // VM arrays have another realm's prototype

const BOARD = {
  project: { state: 'building', name: 'budgeteer', mode: 'auto' },
  inbox: [{ id: '0007', idea: 'export to CSV', status: 'grilling', grillUrl: 'http://localhost:5555/' }],
  jobs: [
    { id: '0004-budget-categories', branch: 'factory/0004-budget-categories', stage: 'review', round: 2, ui: true, depends: ['0003-scaffold'],
      app: { pid: 4242, port: 5174, url: 'http://localhost:5174/' },
      rounds: [{ security: 'CHANGES', code: 'PASS', ux: 'PASS', ui: 'CHANGES' }],
      reviews: { security: 'CHANGES', code: 'PASS', ux: 'PASS', ui: 'pending' } },
    { id: '0005-recurring', stage: 'blocked', blockedBy: ['0004-budget-categories'] },
    { id: '0002-auth', stage: 'needs-human', pr: 12, prUrl: 'https://github.com/o/r/pull/12', reason: 'High-risk: adds a database' },
  ],
};
const BACKLOG = [
  { id: '0003-scaffold', done: true, depends: [], spec: 'specs/budgeteer.md' },
  { id: '0004-budget-categories', done: false, depends: ['0003'], spec: 'specs/budgeteer.md' },
  { id: '0005-recurring', done: false, depends: ['0004'], spec: 'specs/budgeteer.md' },
  { id: '0006-reports', done: false, depends: [], spec: 'specs/budgeteer.md' },
  { id: '0008-dark-mode', done: false, depends: ['0006'], spec: null },
];

const cardsIn = (gridHtml, stage) => (gridHtml.match(new RegExp(`<button class="card ${stage}" data-job="[^"]+"`, 'g')) || []).map((s) => s.match(/data-job="([^"]+)"/)[1]);

test('every stage renders as a column, and cards land in their stage', () => {
  const jobs = D.mergeJobs(BOARD, BACKLOG);
  const grid = D.renderBoard(jobs);
  for (const label of ['Queued', 'Blocked', 'Spec', 'Build', 'Review', 'Approve', 'Merged', 'Needs human']) assert.match(grid, new RegExp(`<b>${label}</b>`));
  assert.deepEqual(cardsIn(grid, 'review'), ['0004-budget-categories']);
  assert.deepEqual(cardsIn(grid, 'blocked'), ['0005-recurring', '0008-dark-mode']);
  assert.deepEqual(cardsIn(grid, 'queued'), ['0006-reports']);
  assert.deepEqual(cardsIn(grid, 'merged'), ['0003-scaffold']);
  assert.deepEqual(cardsIn(grid, 'needs-human'), ['0002-auth']);
  for (const stage of ['spec', 'build', 'approve']) {
    const g = D.renderBoard([{ id: '0009-x', stage }]);
    assert.deepEqual(cardsIn(g, stage), ['0009-x']);
    assert.match(g, /class="working"/);
  }
  assert.deepEqual(cardsIn(D.renderBoard([{ id: '0009-x', stage: 'weird' }]), 'queued'), ['0009-x']);
});

test('blocked cards say what they wait on', () => {
  const jobs = D.mergeJobs(BOARD, BACKLOG);
  assert.match(D.renderCard(jobs.find((j) => j.id === '0005-recurring')), /waits on 0004-budget-categories/);
  assert.match(D.renderCard(jobs.find((j) => j.id === '0008-dark-mode')), /waits on 0006/);
});

test('needs-human cards show the reason and link to their PR', () => {
  const card = D.renderCard(BOARD.jobs[2]);
  assert.match(card, /class="card needs-human"/);
  assert.match(card, /High-risk: adds a database/);
  assert.match(card, /href="https:\/\/github.com\/o\/r\/pull\/12"[^>]*>PR #12/);
  assert.doesNotMatch(D.renderCard({ id: '0002-x', stage: 'needs-human', pr: 3, prUrl: 'javascript:alert(1)' }), /javascript:/);
});

test('each review round is a row of reviewer chips that fill in', () => {
  const card = D.renderCard(BOARD.jobs[0]);
  const rows = card.match(/<div class="round">.*?<\/div>/g);
  assert.equal(rows.length, 2);
  assert.match(rows[0], /R1.*chip CHANGES[^>]*>sec.*chip PASS[^>]*>code.*chip PASS[^>]*>ux.*chip CHANGES[^>]*>ui/);
  assert.match(rows[1], /R2.*chip CHANGES[^>]*>sec.*chip PASS[^>]*>code.*chip PASS[^>]*>ux.*chip pending[^>]*>ui/);
  assert.match(card, /round 2/);
  const twoReviewers = D.renderCard({ id: '0010-api', stage: 'review', round: 1, reviews: { security: 'pending', code: 'pending' } });
  assert.equal((twoReviewers.match(/class="chip /g) || []).length, 2);
});

test('features from the same spec are grouped into one lane', () => {
  const groups = D.groupBySpec(D.mergeJobs(BOARD, BACKLOG));
  assert.deepEqual(plain(groups.map((g) => g.spec)), ['specs/budgeteer.md', '']);
  assert.deepEqual(plain(groups[0].jobs.map((j) => j.id)), ['0003-scaffold', '0004-budget-categories', '0005-recurring', '0006-reports']);
  const grid = D.renderBoard(D.mergeJobs(BOARD, BACKLOG));
  assert.match(grid, /<span class="spec">budgeteer<\/span>/);
  assert.match(grid, /<span class="spec">Standalone features<\/span>/);
});

test('empty board shows a placeholder', () => {
  assert.match(D.renderBoard([]), /No jobs yet/);
});

test('banner: empty repo recommends setting the direction', () => {
  const b = D.bannerFor({ state: 'empty', mode: 'idle' }, []);
  assert.equal(b.title, 'Set the direction');
  assert.equal(b.actions[0].kind, 'direction');
  const html = D.renderBanner(b);
  assert.match(html, /data-state="empty">Set the direction</);
  assert.match(html, /data-action="direction"[^>]*data-idea="Set the direction"/);
});

test('banner: once the direction grill is open it links to it instead', () => {
  const waiting = D.bannerFor({ state: 'empty' }, [{ id: '0001', kind: 'direction', status: 'waiting' }]);
  assert.deepEqual(plain(waiting.actions), []);
  assert.match(waiting.text, /Waiting for the orchestrator/);
  const open = D.bannerFor({ state: 'empty' }, [{ id: '0001', kind: 'direction', status: 'grilling', grillUrl: 'http://localhost:5555/' }]);
  assert.match(D.renderBanner(open), /href="http:\/\/localhost:5555\/"[^>]*>Open the grill/);
});

test('banner: code without project.md recommends mapping it', () => {
  const b = D.bannerFor({ state: 'unmapped' }, []);
  assert.equal(b.title, 'Map this project');
  assert.equal(b.actions[0].idea, 'Map the existing project');
});

test('banner: project with empty backlog recommends adding work', () => {
  const b = D.bannerFor({ state: 'add-work', mode: 'idle' }, []);
  assert.equal(b.title, 'Add work');
  assert.equal(b.actions[0].kind, 'focus');
});

test('banner: ready items offer Run next and Run auto, or say auto is on', () => {
  const idle = D.bannerFor({ state: 'ready', mode: 'idle', backlog: { ready: ['0004-a', '0006-b'] } }, []);
  assert.equal(idle.title, '2 features are ready');
  assert.deepEqual(plain(idle.actions.map((a) => a.command)), ['next', 'auto']);
  const auto = D.bannerFor({ state: 'ready', mode: 'auto', backlog: { ready: ['0004-a'] } }, []);
  assert.equal(auto.title, 'Building in auto mode');
});

test('banner: building state and needs-human alert', () => {
  const b = D.bannerFor({ state: 'building', mode: 'next', needsHuman: ['0002-auth'] }, []);
  assert.equal(b.title, 'Building');
  assert.match(b.text, /then the line stops/);
  assert.equal(b.alert, '1 job needs you: 0002-auth');
  assert.match(D.renderBanner(b), /class="alert">1 job needs you/);
});

test('inbox merges files with grill status and links the open grill', () => {
  const files = [
    { id: '0007', idea: 'export to CSV', kind: '', designed: false },
    { id: '0009', idea: 'dark mode', kind: '', designed: false },
    { id: '0003', idea: 'old', kind: '', designed: true },
  ];
  const items = D.mergeInbox(files, BOARD.inbox);
  assert.deepEqual(plain(items.map((i) => [i.id, i.status])), [['0007', 'grilling'], ['0009', 'waiting']]);
  const html = D.renderInbox(items);
  assert.match(html, /export to CSV.*grilling.*href="http:\/\/localhost:5555\/"/);
  assert.match(D.renderInbox([]), /empty/);
});

test('user text is escaped everywhere', () => {
  const evil = '<img src=x onerror=alert(1)>';
  assert.doesNotMatch(D.renderInbox([{ id: '0001', idea: evil, status: 'waiting' }]), /<img/);
  assert.doesNotMatch(D.renderCard({ id: '0001-x', stage: 'needs-human', reason: evil }), /<img/);
  assert.doesNotMatch(D.md(evil + '\n\n`' + evil + '`'), /<img/);
});

test('markdown renders the shapes agents write', () => {
  const out = D.md('# Spec\n\nVERDICT: PASS\n\n- [x] one\n- two **bold**\n\n```\ncode <b>\n```\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n[pr](https://x.y/1)');
  assert.match(out, /<h1>Spec<\/h1>/);
  assert.match(out, /verdict-PASS/);
  assert.match(out, /<ul><li>☑ one<\/li><li>two <strong>bold<\/strong><\/li><\/ul>/);
  assert.match(out, /<pre><code>code &lt;b&gt;<\/code><\/pre>/);
  assert.match(out, /<th>a<\/th><th>b<\/th><\/tr><tr><td>1<\/td>/);
  assert.match(out, /<a target="_blank" rel="noopener" href="https:\/\/x.y\/1">pr<\/a>/);
});

test('drawer orders job files as the story of the job', () => {
  const files = ['decision.md', 'round-2/review-code.md', 'round-1/review-ui.md', 'build.md', 'round-1/review-security.md', 'feature.md', 'spec.md', 'rework-1.md', 'failure.md', 'round-1/shot.png'];
  assert.deepEqual(plain(D.sortFiles(files)), ['feature.md', 'spec.md', 'build.md', 'rework-1.md', 'round-1/review-security.md', 'round-1/review-ui.md', 'round-1/shot.png', 'round-2/review-code.md', 'decision.md', 'failure.md']);
});
