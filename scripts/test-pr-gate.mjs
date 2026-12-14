import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// Exercise the checked-in inline script, not a second implementation of its rules.
const yaml = readFileSync(new URL('../.github/workflows/pr-gate.yml', import.meta.url), 'utf8');
const script = yaml.split('          script: |\n')[1]?.replace(/^ {12}/gm, '');
assert.ok(script, 'PR gate inline script is required');
const run = new (Object.getPrototypeOf(async function () {}).constructor)('github', 'context', 'core', script);
const fixtures = [
  { name: 'accepted issue', labels: ['accepted'], pass: true },
  { name: 'triaged small fix', labels: ['p1'], pass: true },
  { name: 'unlinked PR', body: '', pass: false },
  { name: 'untriaged issue', labels: [], pass: false },
  { name: 'large triaged fix needs acceptance', labels: ['p0'], lines: 401, pass: false },
  { name: 'large accepted change', labels: ['accepted'], lines: 401, pass: true },
  { name: 'third open PR', labels: ['accepted'], others: 2, pass: false },
];
for (const fixture of fixtures) {
  const failures = [];
  // There are deliberately no write APIs in this mock: any attempted comment/close fails.
  const github = {
    paginate: async () => Array.from({ length: fixture.others ?? 0 }, (_, i) => ({ number: i + 10, user: { login: 'contributor' } })),
    rest: {
      pulls: { list: () => {} },
      issues: { get: async () => ({ data: { labels: fixture.labels ?? [] } }) },
    },
  };
  const context = {
    repo: { owner: 'fixture', repo: 'repo' },
    payload: { pull_request: { number: 1, user: { login: 'contributor' }, body: fixture.body ?? '#42',
      additions: fixture.lines ?? 10, deletions: 0 } },
  };
  await run(github, context, { setFailed: (message) => failures.push(message) });
  assert.equal(failures.length === 0, fixture.pass, fixture.name);
}
console.log(`Passed ${fixtures.length} PR-gate metadata fixtures`);
