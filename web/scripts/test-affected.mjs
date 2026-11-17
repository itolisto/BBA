// Runs the unit tests of the projects whose inputs changed since they last passed (residentialview-web's idea, per project).
//   node scripts/test-affected.mjs [--all] [--dry-run]
//
// A project's key is a hash of its own files, the files of every project it may import (web/CLAUDE.md, "Workspace layout":
// shell -> areas -> widgets -> ui -> core -> api), and the workspace inputs no import shows (angular.json, the lock file,
// tsconfig, the Vitest config, the project's tsconfig.spec.json). The ledger (.state/unit-ledger.json, gitignored) holds the key
// each project last passed with; a project whose key is there is skipped. --all ignores the ledger; plain `npm test` still runs
// everything. A key is recorded only when that project's run exits 0.
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, readdirSync, renameSync, statSync, writeFileSync, existsSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const LEDGER = join(ROOT, '.state', 'unit-ledger.json');
const GLOBAL = ['angular.json', 'package-lock.json', 'tsconfig.json', 'vitest-base.config.mts'];
const all = process.argv.includes('--all');
const dryRun = process.argv.includes('--dry-run');

/** Test projects of angular.json and the folders each one may import, itself first. */
function projects() {
  const angular = JSON.parse(readFileSync(join(ROOT, 'angular.json'), 'utf8'));
  const areas = readdirSync(join(ROOT, 'projects/areas')).map((area) => `projects/areas/${area}`);
  const libs = { core: ['projects/api'], ui: ['projects/core', 'projects/api'], widgets: ['projects/ui', 'projects/core', 'projects/api'] };
  const below = (root) => {
    const name = root.split('/').pop();
    if (root === 'projects/web') return [...areas, 'projects/widgets', ...libs.widgets];
    if (root.startsWith('projects/areas/')) return ['projects/widgets', ...libs.widgets];
    return libs[name] ?? [];
  };
  return Object.entries(angular.projects)
    .filter(([, project]) => project.architect?.test)
    .map(([name, project]) => ({ name, root: project.root, inputs: [project.root, ...below(project.root)] }));
}

function files(path) {
  const full = join(ROOT, path);
  if (!existsSync(full)) return [];
  if (statSync(full).isFile()) return [path];
  return readdirSync(full)
    .sort()
    .flatMap((entry) => files(join(path, entry)));
}

function keyOf(project) {
  const hash = createHash('sha256');
  for (const file of [...GLOBAL, ...project.inputs.flatMap(files)]) {
    hash.update(`${file}\0`);
    hash.update(readFileSync(join(ROOT, file)));
  }
  return hash.digest('hex');
}

function readLedger() {
  try {
    return JSON.parse(readFileSync(LEDGER, 'utf8'));
  } catch {
    return {};
  }
}

const ledger = readLedger();
const plan = projects().map((project) => ({ ...project, key: keyOf(project) }));
const due = plan.filter((project) => all || ledger[project.name] !== project.key);
for (const project of plan) {
  console.log(`${due.includes(project) ? 'run ' : 'skip'} ${project.name} (${relative(ROOT, join(ROOT, project.root))})`);
}
if (dryRun || due.length === 0) process.exit(0);

let failed = false;
for (const project of due) {
  const run = spawnSync('npx', ['ng', 'test', project.name, '--no-watch'], { cwd: ROOT, stdio: 'inherit' });
  if (run.status === 0) {
    ledger[project.name] = project.key;
  } else {
    failed = true;
  }
}
mkdirSync(dirname(LEDGER), { recursive: true });
writeFileSync(`${LEDGER}.tmp`, `${JSON.stringify(ledger, null, 1)}\n`);
renameSync(`${LEDGER}.tmp`, LEDGER);
process.exit(failed ? 1 : 0);
