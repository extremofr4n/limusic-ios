import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

// Exercise the checked-in inline script, not a second implementation of its rules.
const yaml = readFileSync(new URL('../.github/workflows/pr-gate.yml', import.meta.url), 'utf8');
const script = yaml.split('          script: |\n')[1]?.replace(/^ {12}/gm, '');
assert.ok(script, 'PR gate inline script is required');
const run = new (Object.getPrototypeOf(async function () {}).constructor)('github', 'context', 'core', script);
// Evaluate the checked-in job condition with GitHub's relevant expression functions.
const condition = yaml.match(/    if: >-\n([\s\S]*?)    runs-on:/)?.[1]?.trim()
  .replace(/^\$\{\{\s*/, '').replace(/\s*\}\}$/, '');
assert.ok(condition, 'author exemption condition is required');
const gateApplies = new Function('contains', 'fromJSON', 'github', `return (${condition});`);
const fixtures = [
  { name: 'accepted issue', labels: ['accepted'], pass: true },
  { name: 'triaged small fix', labels: ['p1'], pass: true },
  { name: 'unlinked PR', body: '', pass: false },
  { name: 'untriaged issue', labels: [], pass: false },
  { name: 'large triaged fix needs acceptance', labels: ['p0'], lines: 401, pass: false },
  { name: 'large accepted change', labels: ['accepted'], lines: 401, pass: true },
  { name: 'third open PR including drafts', labels: ['accepted'], others: 2, pass: false },
  { name: 'owner with six drafts', association: 'OWNER', others: 5, body: '', lines: 2000, skipped: true, pass: true },
  { name: 'member with six drafts', association: 'MEMBER', others: 5, skipped: true, pass: true },
  { name: 'bot exemption', type: 'Bot', others: 5, skipped: true, pass: true },
];
for (const fixture of fixtures) {
  const failures = [];
  let apiReads = 0;
  // There are deliberately no write APIs in this mock: any attempted comment/close fails.
  const github = {
    paginate: async () => { apiReads++; return Array.from({ length: fixture.others ?? 0 }, (_, i) => ({ number: i + 10, draft: true, user: { login: 'contributor' } })); },
    rest: {
      pulls: { list: () => {} },
      issues: { get: async () => ({ data: { labels: fixture.labels ?? [] } }) },
    },
  };
  const context = {
    repo: { owner: 'fixture', repo: 'repo' },
    payload: { pull_request: { number: 1, author_association: fixture.association ?? 'CONTRIBUTOR', user: { login: 'contributor', type: fixture.type ?? 'User' }, body: fixture.body ?? '#42',
      additions: fixture.lines ?? 10, deletions: 0 } },
  };
  const applies = gateApplies((items, value) => items.includes(value), JSON.parse,
    { event: { pull_request: context.payload.pull_request } });
  assert.equal(!applies, fixture.skipped ?? false, `${fixture.name}: exemption`);
  if (applies) await run(github, context, { setFailed: (message) => failures.push(message) });
  if (fixture.skipped) assert.equal(apiReads, 0, `${fixture.name}: skip before API validation`);
  assert.equal(failures.length === 0, fixture.pass, fixture.name);
}
console.log(`Passed ${fixtures.length} PR-gate metadata fixtures`);
