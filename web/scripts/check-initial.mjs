// Checks that the initial bundle holds only what the shell needs (web/CLAUDE.md, "Workspace layout", "The initial bundle").
//   ng build --stats-json && node scripts/check-initial.mjs
// Reads the bundler's metafile of the last production build (dist/web/browser-stats.json) and follows the static imports from
// `main`: those chunks load before the first screen. They must hold no area code but the menus (`<area>.menu.ts`), nothing of
// `widgets`, and no generated service but `AuthApi` (the session's). The size budget in angular.json cannot see one area's code
// slipping in once the initial bundle is far below it; this check names the file and why it is there.
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const STATS = join(ROOT, 'dist', 'web', 'browser-stats.json');

const RULES = [
  { test: (file) => /(^|\/)projects\/areas\//.test(file) && !/\.menu\.ts$/.test(file), why: 'area code other than its menu' },
  { test: (file) => /(^|\/)projects\/widgets\//.test(file), why: 'widgets' },
  { test: (file) => /(^|\/)projects\/api\/[^/]+\.api\.ts$/.test(file) && !/\/auth\.api\.ts$/.test(file), why: 'a generated service' }
];

if (!existsSync(STATS)) {
  console.error(`check-initial: ${STATS} not found; run ng build --stats-json first`);
  process.exit(2);
}
const stats = JSON.parse(readFileSync(STATS, 'utf8'));
const outputs = stats.outputs;
const main = Object.keys(outputs).find((name) => /(^|\/)main-[^/]*\.js$/.test(name));
if (!main) {
  console.error('check-initial: no main chunk in the stats');
  process.exit(2);
}

// The initial chunks: main and every chunk it imports statically (a dynamic import is a lazy chunk).
const initial = new Set();
const visit = (name) => {
  if (initial.has(name) || !outputs[name]) return;
  initial.add(name);
  for (const record of outputs[name].imports ?? []) if (record.kind === 'import-statement') visit(record.path);
};
visit(main);

// The static import chain from main.ts to a file, to say why it is in the initial bundle.
const inputs = stats.inputs ?? {};
const entry = Object.keys(inputs).find((file) => file.endsWith('projects/web/src/main.ts'));
function chainTo(target) {
  if (!entry) return [];
  const previous = new Map([[entry, null]]);
  const queue = [entry];
  while (queue.length > 0) {
    const current = queue.shift();
    if (current === target) break;
    for (const record of inputs[current]?.imports ?? []) {
      if (record.kind !== 'import-statement' || previous.has(record.path)) continue;
      previous.set(record.path, current);
      queue.push(record.path);
    }
  }
  if (!previous.has(target)) return [];
  const chain = [];
  for (let file = target; file; file = previous.get(file)) chain.unshift(file);
  return chain;
}

let bytes = 0;
const problems = [];
for (const name of initial) {
  bytes += outputs[name].bytes;
  for (const [file, info] of Object.entries(outputs[name].inputs ?? {})) {
    if (info.bytesInOutput === 0) continue;
    const rule = RULES.find((candidate) => candidate.test(file));
    if (rule) problems.push({ file, why: rule.why, chain: chainTo(file) });
  }
}

// The `@bba/ui` barrel reaches every ui file, so reached from main it would put every component an area uses (and the Material
// behind it) in the initial bundle: the shell imports ui by file (`@bba/ui/<file>`).
for (const barrel of Object.keys(inputs).filter((file) => /(^|\/)projects\/ui\/src\/public-api\.ts$/.test(file))) {
  const chain = chainTo(barrel);
  if (chain.length > 0) problems.push({ file: barrel, why: 'the @bba/ui barrel, reached from main', chain });
}

if (problems.length > 0) {
  console.error(`check-initial: the initial bundle holds code that belongs in a lazy chunk (web/CLAUDE.md, "The initial bundle"):`);
  for (const { file, why, chain } of problems) {
    console.error(`  ${file} (${why})`);
    if (chain.length > 0) console.error(`    imported through: ${chain.join(' -> ')}`);
  }
  process.exit(1);
}
console.log(`initial bundle ok: ${initial.size} chunks, ${(bytes / 1000).toFixed(1)} kB of JavaScript`);
