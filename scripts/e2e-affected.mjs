// Chooses the e2e specs a change can affect, and remembers which ones last passed (test-affected.mjs's idea, per spec file).
//   node scripts/e2e-affected.mjs select [--all] [--pending <file>]        print the specs to run (paths relative to web/)
//   node scripts/e2e-affected.mjs record --pending <file> --report <json> [--log <api log>] [--filtered] [--exit-code <n>]
//   node scripts/e2e-affected.mjs explain [<spec>...]                       why a spec is selected: areas, modules, changed parts
//   node scripts/e2e-affected.mjs changed --from <rev> [--to <rev>]         the specs a git range would select (spec files ignored)
//   node scripts/e2e-affected.mjs check                                     the map check; exit 1 on a problem
//   node scripts/e2e-affected.mjs backtest [--last <n>]                     did past commits' edited specs fall in the selection?
//
// One function, two uses: inputsOf(spec) is the set of repository files a spec depends on, grouped in named units (unitOf(path) is a
// pure function of the path). The spec's key is a hash of those units' contents, so the ledger (web/.state/e2e-ledger.json, gitignored)
// holds, per spec, the key it last fully passed with and a spec whose current key is there is skipped; and a changed path selects the
// specs whose units contain unitOf(path). The inputs, in the parts the ledger records:
//   spec        the spec file, the web/e2e/support files it imports (transitively) and the fixtures they read
//   global      the Playwright config, the e2e support every spec runs through, the web build config, scripts/e2e.sh, the compose file,
//               backend/openapi.json (the generated web client derives from it)
//   shared-web  web/projects/{core,ui,widgets,web}
//   areas       web/projects/areas/<area> for every area the spec reaches: DERIVED from the route paths it opens (goto and every
//               route literal in the spec and its support files, routes read from app.routes.ts), the menu entries it opens by id
//               (the *.menu.ts files), plus what e2e/areas.json declares
//   backend     the shared backend (base modules, app, build files) and src/main of every feature module in the spec's closure
//   db          bootstrap, seeds and the migrations whose prefix belongs to a module in the closure
// A spec's backend modules start from its FOOTPRINT: the operations of backend/openapi.json it really called on its last passing run
// (web/e2e/support/serve-dist.mjs logs each /api request when BBA_E2E_API_LOG is set; `record` joins the log to the tests of
// Playwright's JSON report by time, the specs running one at a time) with the calls nearly every spec makes (the shell's own) left
// out, and a path openapi.json does not know counts as every module. A spec with no footprint yet starts from the static derivation:
// the @bba/api/<tag> imports of its areas, the /api/v1 paths its code calls directly and areas.json. Either way the modules close over
// downward (the modules each one may depend on, the table of backend/CLAUDE.md "Modules", read as ModuleDependencyTest reads it) and
// upward (a module that implements an interface declared in the `api` package of a module the spec reaches: PeriodCloseChecks,
// FelCertifier, ..., scanned from the Kotlin sources), where areas.json "upward": "usage" (the default) adds the implementer only when
// the spec's footprint has an operation whose tag is a use-case prefix whose main code USES the interface (the period close runs
// the PeriodCloseChecks; listing accounts does not), "seeds" whenever the spec reaches the declaring module itself (and for a spec
// with no footprint yet), and "closure" follows both edges to a fixpoint. BBA_E2E_UPWARD overrides the mode for a probe.
// The footprints (web/.state/e2e-footprint.json) are refreshed only for the spec files that passed in full, like the ledger.
// A spec the map cannot resolve takes every input (fail safe); the smoke set (areas.json) takes every input too. Version lines that the
// release commit rewrites (package.json, package-lock.json, build.gradle.kts) are hashed as a fixed token and db/VERSION is left out.
// A key is recorded only for a spec whose every test passed (or was skipped by the spec itself) in Playwright's JSON report.
import { spawnSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, readdirSync, renameSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join, posix, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

export const REPO = resolve(dirname(fileURLToPath(import.meta.url)), '..');
export const WEB = join(REPO, 'web');
// The ledger, the footprints and the pending keys live beside the unit-test ledger of web/ (web/.state/, gitignored).
const STATE = join(WEB, '.state');
const LEDGER = process.env['BBA_E2E_LEDGER'] ?? join(STATE, 'e2e-ledger.json');
const FOOTPRINT = process.env['BBA_E2E_FOOTPRINT'] ?? join(STATE, 'e2e-footprint.json');
const DEFAULT_PENDING = join(STATE, 'e2e-pending.json');
const VERSION_TOKEN = '<release>';
const PARTS = ['spec', 'global', 'shared-web', 'areas', 'backend', 'db'];
const BASE_WORDS = ['kernel', 'platform', 'audit', 'auth'];
const SHARED_WEB = ['core', 'ui', 'widgets', 'web'];

const sha = (data) => createHash('sha256').update(data).digest('hex');
const rel = (path) => posix.relative(REPO.split('\\').join('/'), path.split('\\').join('/'));

// ---------------------------------------------------------------------------------------------------------------- repository

function git(args) {
  const run = spawnSync('git', args, { cwd: REPO, encoding: 'utf8', maxBuffer: 1 << 29 });
  if (run.status !== 0) throw new Error(`git ${args.join(' ')}: ${run.stderr}`);
  return run.stdout;
}

let filesCache;
/** Every file of the working tree git knows or would add (tracked and untracked, ignored left out), repo-relative, sorted. */
export function repoFiles() {
  filesCache ??= git(['ls-files', '-co', '--exclude-standard', '-z'])
    .split('\0')
    .filter((path) => path && existsSync(join(REPO, path)))
    .sort();
  return filesCache;
}

const textCache = new Map();
function textOf(path) {
  if (!textCache.has(path)) textCache.set(path, readFileSync(join(REPO, path), 'utf8'));
  return textCache.get(path);
}

// --------------------------------------------------------------------------------------------------------- version normalisation

/**
 * The text a file is hashed as: the version values that every release commit rewrites (scripts/version.py) become a fixed token and
 * db/VERSION is left out, so a release commit changes no key. A pure function of (path, text).
 */
export function normaliseVersion(path, text) {
  switch (path) {
    case 'db/VERSION':
      return '';
    case 'web/package.json':
      return text.replace(/^(\s*"version"\s*:\s*)"[^"]*"/m, `$1"${VERSION_TOKEN}"`);
    case 'web/package-lock.json':
      return text
        .replace(/^(  "version"\s*:\s*)"[^"]*"/m, `$1"${VERSION_TOKEN}"`)
        .replace(/("packages"\s*:\s*\{\s*""\s*:\s*\{[^}]*?"version"\s*:\s*)"[^"]*"/, `$1"${VERSION_TOKEN}"`);
    case 'backend/build.gradle.kts':
      return text.replace(/^(\s*version\s*=\s*")[^"]*(")/m, `$1${VERSION_TOKEN}$2`);
    default:
      return text;
  }
}

// ---------------------------------------------------------------------------------------------------------------------- config

let configCache;
function config() {
  configCache ??= JSON.parse(readFileSync(join(WEB, 'e2e', 'areas.json'), 'utf8'));
  return configCache;
}

// -------------------------------------------------------------------------------------------------------------- module table

/**
 * The table of backend/CLAUDE.md, "Modules", the way ModuleDependencyTest.ModuleTable reads it: the third column is module names and
 * the words nothing, base and all. The Prefixes column is prose, so only its leading all-caps tokens count ("COA, PER, JRN, the
 * exchange rates (...)" gives coa, per, jrn; "TAX and the legal parameters" gives tax).
 */
export function parseModuleTable(markdown) {
  const section = markdown.split('\n## Modules\n')[1]?.split('\n## ')[0];
  if (!section) throw new Error('backend/CLAUDE.md: no "## Modules" section');
  const base = new Set(
    (section.match(/^base = (.+?)\.$/m)?.[1] ?? '')
      .split(',')
      .map((word) => word.trim())
      .filter(Boolean)
  );
  const rows = section
    .split('\n')
    .filter((line) => line.startsWith('| `'))
    .map((line) =>
      line
        .replace(/^\||\|$/g, '')
        .split('|')
        .map((cell) => cell.trim())
    );
  const names = rows.map((row) => row[0].replaceAll('`', ''));
  const modules = new Map();
  for (const row of rows) {
    const name = row[0].replaceAll('`', '');
    const prefixes = [];
    for (const piece of row[1].split(',').map((p) => p.trim())) {
      const match = piece.match(/^([A-Z]{2,5})(?: and\b.*)?$/);
      if (!match) break;
      prefixes.push(match[1].toLowerCase());
    }
    const deps = new Set(
      row[2]
        .split(',')
        .map((word) => word.trim())
        .filter(Boolean)
        .flatMap((word) => {
          if (word === 'nothing') return [];
          if (word === 'base') return [...base];
          if (word === 'all') return names.filter((other) => other !== name && other !== 'test-support');
          return [word];
        })
    );
    modules.set(name, { name, prefixes, deps });
  }
  return { modules, base };
}

let tableCache;
function moduleTable() {
  if (!tableCache) {
    const parsed = parseModuleTable(textOf('backend/CLAUDE.md'));
    const features = [...parsed.modules.keys()].filter((name) => !parsed.base.has(name) && name !== 'test-support' && name !== 'app');
    const prefixModules = new Map();
    for (const module of parsed.modules.values()) {
      for (const prefix of module.prefixes) prefixModules.set(prefix, new Set([module.name]));
    }
    for (const [prefix, extra] of Object.entries(config().migrationPrefixModules ?? {})) {
      const modules = prefixModules.get(prefix) ?? new Set();
      for (const name of extra) modules.add(name);
      prefixModules.set(prefix, modules);
    }
    // A prefix of a base module (aud, auth) is a shared input: it is in db-shared, see unitOf.
    const basePrefixes = new Set([...parsed.base].flatMap((name) => parsed.modules.get(name)?.prefixes ?? []));
    tableCache = { ...parsed, features, prefixModules, basePrefixes };
  }
  return tableCache;
}

/** The feature modules a use-case prefix or an @bba/api tag (`prl`, `coa`, `auth`) belongs to; base means none (always in). */
function modulesOfTag(tag) {
  const table = moduleTable();
  if (table.basePrefixes.has(tag)) return [];
  const found = table.prefixModules.get(tag);
  return found ? [...found] : null;
}

// --------------------------------------------------------------------------------------------------------------------- routes

let routesCache;
/** The first path segment of every route of app.routes.ts, with the area it loads (null: the shell's own page). */
function routes() {
  if (!routesCache) {
    const text = textOf('web/projects/web/src/app/app.routes.ts');
    const segments = new Map();
    const chunks = text.split(/(?=\bpath:\s*')/);
    for (const chunk of chunks) {
      const path = chunk.match(/^path:\s*'([^']*)'/)?.[1];
      if (!path || path === '**') continue;
      const area = chunk.match(/withNamespace\(\s*'areas\/([a-z-]+)'/)?.[1] ?? null;
      segments.set(path, area);
    }
    routesCache = segments;
  }
  return routesCache;
}

let menusCache;
/** Menu entry id -> the first segment of its route, from the areas' *.menu.ts and the shell's rail.ts (`id: '...'` then `route: '...'`). */
function menuRoutes() {
  if (!menusCache) {
    menusCache = new Map();
    const files = repoFiles().filter((path) =>
      /^web\/projects\/(areas\/[a-z-]+\/src\/[\w.-]+\.menu\.ts|web\/src\/app\/shell\/rail\.ts)$/.test(path)
    );
    for (const path of files) {
      for (const chunk of textOf(path).split(/(?=\bid:\s*')/)) {
        const id = chunk.match(/^id:\s*'([\w-]+)'/)?.[1];
        const route = chunk.match(/\broute:\s*'\/([\w-]*)/)?.[1];
        if (id && route && !menusCache.has(id)) menusCache.set(id, route);
      }
    }
  }
  return menusCache;
}

function areaDirs() {
  return readdirSync(join(WEB, 'projects', 'areas'), { withFileTypes: true })
    .filter((entry) => entry.isDirectory())
    .map((entry) => entry.name)
    .sort();
}

// ------------------------------------------------------------------------------------------------------------------ openapi

let openapiCache;
function openapiPaths() {
  if (!openapiCache) {
    const json = JSON.parse(textOf('backend/openapi.json'));
    openapiCache = Object.entries(json.paths).map(([path, item]) => ({
      path,
      segments: path.split('/').filter(Boolean),
      tags: [...new Set(Object.values(item).flatMap((operation) => operation?.tags ?? []))].map((tag) => tag.toLowerCase()),
      operations: new Map(
        Object.entries(item)
          .filter(([, operation]) => operation && typeof operation === 'object' && Array.isArray(operation.tags))
          .map(([method, operation]) => [method.toUpperCase(), operation.tags.map((tag) => tag.toLowerCase())])
      )
    }));
  }
  return openapiCache;
}

const operationCache = new Map();
/**
 * The OpenAPI operation a request `METHOD /api/v1/...` (no query) belongs to: `{ op: 'GET /api/v1/payroll/runs/{id}', tags }`, or null
 * when no path template of backend/openapi.json fits. A static segment beats a `{param}` one (`/accounts/lookup` over `/accounts/{id}`);
 * a path that fits only under another method still counts, the method is then not checked.
 */
export function matchOperation(method, rawPath) {
  const id = `${method} ${rawPath}`;
  if (operationCache.has(id)) return operationCache.get(id);
  const segments = rawPath.split('?')[0].split('/').filter(Boolean);
  let best = null;
  for (const candidate of openapiPaths()) {
    if (candidate.segments.length !== segments.length) continue;
    let statics = 0;
    const fits = candidate.segments.every((segment, i) => {
      if (segment.startsWith('{')) return true;
      statics++;
      return segment === segments[i];
    });
    if (!fits) continue;
    const withMethod = candidate.operations.has(method);
    const score = statics * 2 + (withMethod ? 1 : 0);
    if (!best || score > best.score) best = { score, candidate, withMethod };
  }
  const found = best && {
    op: `${best.withMethod ? method : (best.candidate.operations.keys().next().value ?? method)} ${best.candidate.path}`,
    tags: best.withMethod ? best.candidate.operations.get(method) : best.candidate.tags
  };
  operationCache.set(id, found);
  return found;
}

/** The tags of an operation key (`GET /api/v1/x/{id}`) written by a footprint, or null when the contract no longer has it. */
function tagsOfOperation(op) {
  const [method, path] = op.split(' ');
  const found = openapiPaths().find((candidate) => candidate.path === path);
  return found?.operations.get(method) ?? found?.tags ?? null;
}

/** The tags of the openapi paths a literal `/api/v1/...` of the spec code can reach (literal segments are a prefix; `${..}` is any). */
export function tagsOfApiLiteral(literal) {
  const segments = literal.split('/').filter(Boolean).slice(2);
  if (segments.length === 0 || segments[0].includes('${')) return null;
  const tags = new Set();
  for (const path of openapiPaths()) {
    const tail = path.segments.slice(2);
    if (segments.length > tail.length) continue;
    const matches = segments.every((segment, i) => segment.includes('${') || tail[i].startsWith('{') || tail[i] === segment);
    if (matches) for (const tag of path.tags) tags.add(tag);
  }
  return tags;
}

// ------------------------------------------------------------------------------------------------------ upward implementations

/** The index just after the `)` that closes the `(` at `open`, or -1; strings are skipped. */
function closingParen(text, open) {
  let depth = 0;
  for (let i = open; i < text.length; i++) {
    const c = text[i];
    if (c === '"' || c === "'") {
      for (i++; i < text.length && text[i] !== c; i++) if (text[i] === '\\') i++;
    } else if (c === '(') depth++;
    else if (c === ')' && --depth === 0) return i + 1;
  }
  return -1;
}

/** Names a Kotlin file's class, object and interface headers list as supertypes. */
export function supertypesOf(source) {
  const names = new Set();
  const header = /\b(?:class|object|interface)\b[ \t]*([A-Za-z_]\w*)?/g;
  for (let match; (match = header.exec(source));) {
    let i = match.index + match[0].length;
    const skip = () => {
      while (i < source.length && /\s/.test(source[i])) i++;
    };
    skip();
    if (source[i] === '<') {
      let depth = 0;
      for (; i < source.length; i++) {
        if (source[i] === '<') depth++;
        else if (source[i] === '>' && --depth === 0) {
          i++;
          break;
        }
      }
      skip();
    }
    // A constructor, with its annotations and defaults.
    const constructor = source.slice(i).match(/^(?:(?:private|internal|public)\s+)?(?:constructor\s*)?(?=\()/);
    if (constructor) {
      const end = closingParen(source, i + constructor[0].length);
      if (end < 0) continue;
      i = end;
      skip();
    }
    if (source[i] !== ':') continue;
    let end = i + 1;
    for (let depth = 0; end < source.length; end++) {
      const c = source[end];
      if (c === '(' || c === '<') depth++;
      else if (c === ')' || c === '>') depth--;
      else if (c === '{' && depth <= 0) break;
      else if (c === '\n' && depth <= 0) {
        const before = source.slice(i + 1, end).trimEnd();
        const after = source.slice(end).trimStart();
        if (!before.endsWith(',') && !after.startsWith(',')) {
          // A body-less class ends at the line; keep a supertype that continues on the next line only after ':' or ','.
          if (before !== '' && !/:\s*$/.test(before)) break;
        }
      }
    }
    for (const word of source.slice(i + 1, end).matchAll(/\b([A-Z]\w*)\b/g)) names.add(word[1]);
  }
  return names;
}

let upwardCache;
/**
 * The upward edges: `implementer` implements an interface `iface` declared in the `api` package of `declarer`, a feature module that
 * is not the implementer (backend/CLAUDE.md, "Needing something from above"). Interfaces of base modules are left out.
 */
export function upwardEdges() {
  if (!upwardCache) {
    const features = new Set(moduleTable().features);
    const edges = new Map();
    for (const path of repoFiles()) {
      const match = path.match(/^backend\/modules\/([a-z-]+)\/src\/main\/kotlin\/.*\.kt$/);
      if (!match || !features.has(match[1])) continue;
      const implementer = match[1];
      const source = textOf(path);
      const imported = new Map();
      for (const found of source.matchAll(/^import com\.bbacore\.([a-z]+)\.api(?:\.[a-z]+)*\.([A-Z]\w*)\s*$/gm)) {
        if (found[1] !== implementer && features.has(found[1])) imported.set(found[2], found[1]);
      }
      if (imported.size === 0) continue;
      for (const name of supertypesOf(source)) {
        const declarer = imported.get(name);
        if (declarer) edges.set(`${declarer}|${implementer}|${name}`, { declarer, implementer, iface: name, file: path });
      }
    }
    upwardCache = [...edges.values()].sort((a, b) =>
      `${a.declarer}${a.iface}${a.implementer}`.localeCompare(`${b.declarer}${b.iface}${b.implementer}`)
    );
  }
  return upwardCache;
}

let usageCache;
/**
 * Where each upward interface is USED: for every `declarer|iface` of the upward edges, the use-case prefixes (= OpenAPI tags) of the
 * packages whose main code refers to it, other than its declaration and the classes that implement it (an implementer answers; it
 * does not call). A file refers to it when it imports it from the declaring package, or sits in that package, and names it outside
 * a comment. The prefix of a file is its sub-package under `com.bbacore.<module>` when that is one of the module's prefixes (the
 * table of backend/CLAUDE.md, plus areas.json "packagePrefixes" such as `ledger.fx` -> int); a file in the module's root, `api`
 * or any other common package counts for every prefix of its module.
 */
export function interfaceUsage() {
  if (!usageCache) {
    const table = moduleTable();
    const edges = upwardEdges();
    const wanted = new Map();
    for (const edge of edges)
      wanted.set(`${edge.declarer}|${edge.iface}`, { declarer: edge.declarer, iface: edge.iface, tags: new Set(), files: [] });
    const stripped = (source) => source.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '');
    const files = repoFiles()
      .map((path) => ({ path, module: path.match(/^backend\/modules\/([a-z-]+)\/src\/main\/kotlin\/.*\.kt$/)?.[1] }))
      .filter((file) => file.module && table.features.includes(file.module));
    const info = files.map((file) => {
      const source = textOf(file.path);
      const pkg = source.match(/^package ([\w.]+)/m)?.[1] ?? '';
      return { ...file, source, pkg, code: stripped(source) };
    });
    for (const item of wanted.values()) {
      const declaration = new RegExp(`\\b(?:interface|class|object)\\s+${item.iface}\\b`);
      const home = info.find((file) => file.module === item.declarer && declaration.test(file.code));
      const declaredIn = home?.pkg ?? `com.bbacore.${item.declarer}.api`;
      const word = new RegExp(`\\b${item.iface}\\b`);
      const imports = new RegExp(`^import ${declaredIn.replaceAll('.', '\\.')}\\.${item.iface}\\s*$`, 'm');
      for (const file of info) {
        if (file === home || !word.test(file.code)) continue;
        if (!(file.pkg === declaredIn || imports.test(file.source))) continue;
        if (supertypesOf(file.code).has(item.iface)) continue;
        const sub = file.pkg.split('.')[3];
        const own = table.modules.get(file.module).prefixes;
        const aliased = config().packagePrefixes?.[`${file.module}.${sub}`];
        const tags = aliased ?? (sub && own.includes(sub) ? [sub] : own);
        for (const tag of tags) item.tags.add(tag);
        item.files.push(file.path);
      }
    }
    usageCache = wanted;
  }
  return usageCache;
}

// ----------------------------------------------------------------------------------------------------------------------- units

const GLOBAL_FILES = new Set([
  'web/playwright.config.ts',
  'web/e2e/support/global-setup.ts',
  'web/e2e/support/stack.ts',
  'web/e2e/support/serve-dist.mjs',
  'web/proxy.e2e.conf.mjs',
  'web/angular.json',
  'web/package.json',
  'web/package-lock.json',
  'web/scripts/generate-api.mjs',
  'scripts/e2e.sh',
  'docker-compose.yml',
  'backend/openapi.json'
]);

/** The prefix of a migration name (`V<ts>__<prefix>_...`), or null. */
export function migrationPrefix(path) {
  return path.match(/^db\/migrations\/V\d+__([a-z0-9]+)_/)?.[1] ?? null;
}

/**
 * The unit a repository path belongs to, or null when it is no input of any spec. A pure function of the path string (so it works for
 * a deleted or historical path); the config and the module table only decide which units a given spec contains.
 */
export function unitOf(path) {
  if (/\.md$/.test(path) || path === 'db/VERSION' || path.endsWith('.DS_Store')) return null;
  if (GLOBAL_FILES.has(path) || /^web\/tsconfig[^/]*\.json$/.test(path)) return 'global';
  if ((config().globalInputs ?? []).includes(path)) return 'global';
  if (path.startsWith('web/e2e/fixtures/')) return 'fixtures';
  if (path === 'web/e2e/areas.json' || path.startsWith('web/e2e/.auth/')) return null;
  if (path.startsWith('web/e2e/')) return `file:${path}`;
  const web = path.match(/^web\/projects\/([a-z-]+)\/(.*)$/);
  if (web) {
    if (/\.(spec|test)\.ts$/.test(path) || /\/tsconfig\.spec\.json$/.test(path)) return null;
    if (web[1] === 'areas') {
      const area = web[2].match(/^([a-z-]+)\//)?.[1];
      return area ? `area:${area}` : null;
    }
    return SHARED_WEB.includes(web[1]) ? 'shared-web' : null;
  }
  const module = path.match(/^backend\/modules\/([a-z-]+)\/(.*)$/);
  if (module) {
    if (module[1] === 'test-support') return null;
    if (!module[2].startsWith('src/main/') && module[2] !== 'build.gradle.kts') return null;
    return moduleTable().features.includes(module[1]) ? `mod:${module[1]}` : 'backend-shared';
  }
  if (
    /^backend\/(app\/src\/main\/|app\/build\.gradle\.kts$|build\.gradle\.kts$|settings\.gradle\.kts$|gradle\.properties$|buildSrc\/|gradle\/)/.test(
      path
    )
  ) {
    return 'backend-shared';
  }
  if (path.startsWith('db/bootstrap/') || path.startsWith('db/seeds/')) return 'db-shared';
  if (path.startsWith('db/migrations/')) {
    const prefix = migrationPrefix(path);
    const table = moduleTable();
    if (!prefix || !table.prefixModules.has(prefix) || (config().migrationPrefixesForAll ?? []).includes(prefix)) return 'db-shared';
    return `mig:${prefix}`;
  }
  return null;
}

/** The hashes of every unit of the working tree now. */
export const currentHashes = () => unitHashes();

let hashesCache;
/** unit -> hash of its files' paths and (version-normalised) contents. */
function unitHashes() {
  if (!hashesCache) {
    const lines = new Map();
    for (const path of repoFiles()) {
      const unit = unitOf(path);
      if (!unit) continue;
      const text =
        path === 'web/package.json' || path === 'web/package-lock.json' || path === 'backend/build.gradle.kts' || path === 'db/VERSION'
          ? null
          : undefined;
      const data = text === undefined ? readFileSync(join(REPO, path)) : normaliseVersion(path, textOf(path));
      if (!lines.has(unit)) lines.set(unit, []);
      lines.get(unit).push(`${path}\0${sha(data)}\n`);
    }
    hashesCache = new Map([...lines].map(([unit, list]) => [unit, sha(list.join(''))]));
  }
  return hashesCache;
}

const EMPTY = sha('');
const partHash = (units, hashes = unitHashes()) =>
  sha(
    [...units]
      .sort()
      .map((unit) => `${unit}\0${hashes.get(unit) ?? EMPTY}\n`)
      .join('')
  );

// ------------------------------------------------------------------------------------------------------------------ analysis

const SOURCE = /\.(?:ts|mjs|js)$/;

function resolveImport(from, specifier) {
  const base = posix.normalize(posix.join(posix.dirname(from), specifier));
  for (const candidate of [base, `${base}.ts`, `${base}.mjs`, `${base}.js`, `${base}.json`, `${base}/index.ts`]) {
    if (existsSync(join(REPO, candidate)) && statSync(join(REPO, candidate)).isFile()) return candidate;
  }
  return null;
}

/** The spec file and the files it imports through relative paths, transitively. */
function importClosure(spec, issues) {
  const seen = new Set([spec]);
  const queue = [spec];
  while (queue.length > 0) {
    const file = queue.pop();
    if (!SOURCE.test(file)) continue;
    const text = textOf(file);
    for (const found of text.matchAll(/(?:\bfrom\s+|\bimport\s*\(\s*|\bimport\s+|\brequire\(\s*)['"](\.{1,2}\/[^'"]+)['"]/g)) {
      const target = resolveImport(file, found[1]);
      if (!target) issues.push(`unresolved import ${found[1]} in ${file}`);
      else if (!seen.has(target)) {
        seen.add(target);
        queue.push(target);
      }
    }
  }
  return [...seen].sort();
}

/** The text of the first argument of each `goto(` call in `text`. */
function gotoArguments(text) {
  const args = [];
  for (const match of text.matchAll(/\bgoto\(\s*/g)) {
    let i = match.index + match[0].length;
    const start = i;
    let depth = 0;
    for (; i < text.length; i++) {
      const c = text[i];
      if (c === '"' || c === "'") {
        for (i++; i < text.length && text[i] !== c; i++) if (text[i] === '\\') i++;
      } else if (c === '`') {
        for (i++; i < text.length && text[i] !== '`'; i++) if (text[i] === '\\') i++;
      } else if (c === '(' || c === '[' || c === '{') depth++;
      else if (c === ')' || c === ']' || c === '}') {
        if (depth === 0) break;
        depth--;
      } else if (c === ',' && depth === 0) break;
    }
    args.push({ arg: text.slice(start, i).trim(), at: match.index });
  }
  return args;
}

/** The constants of the files (`const X = '/seg...'`) and the first window of text of each function named X. */
function declarations(files) {
  const constants = new Map();
  const functions = new Map();
  for (const file of files) {
    if (!SOURCE.test(file)) continue;
    const text = textOf(file);
    for (const found of text.matchAll(/\bconst\s+([A-Za-z_]\w*)\s*(?::[^=\n]+)?=\s*(['"`])((?:\\.|(?!\2)[^\\])*)\2/g)) {
      if (!constants.has(found[1])) constants.set(found[1], found[3]);
    }
    for (const found of text.matchAll(
      /\b(?:async\s+)?function\s+([A-Za-z_]\w*)|\bconst\s+([A-Za-z_]\w*)\s*(?::[^=\n]+)?=\s*(?:async\s*)?(?:\([^)]*\)|\w+)\s*(?::[^=\n]+)?=>/g
    )) {
      const name = found[1] ?? found[2];
      const rest = text.slice(found.index + 1);
      const end = rest.search(/\n(?:export |async |function |const |let |interface |type |class |\})/);
      functions.set(name, (functions.get(name) ?? '') + rest.slice(0, end < 0 ? rest.length : end));
    }
  }
  return { constants, functions };
}

/** The first segment of a `/seg...` path, null when it does not start like one, '' for the root. */
const firstSegment = (path) => (path.startsWith('/') ? path.slice(1).match(/^([\w-]*)/)[1] : null);

/** Route literals of a text: every quote followed by `/seg` of a known route (`'/nomina/...'`, `` `/ventas?x` ``, regex `\/ventas`). */
function routeLiterals(text, known) {
  const alternatives = [...known].filter(Boolean).map((segment) => segment.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'));
  const pattern = new RegExp(`(?:['"\`]|\\\\)\\/(${alternatives.join('|')})(?![\\w-])`, 'g');
  return [...text.matchAll(pattern)].map((found) => found[1]);
}

/** Why a `goto(arg)` cannot be resolved, or null. A literal path of a known route, a constant or function that holds one, or a parameter is. */
function gotoProblem(rawArg, at, file, known, declared) {
  const arg = rawArg.replace(/^await\s+/, '');
  if (/^page\.url\(\)$/.test(arg)) return null;
  const literal = arg.match(/^['"`](\/[^'"`]*)/);
  if (literal) {
    if (literal[1].startsWith('/$')) return `goto(${arg}) starts with a template expression`;
    const segment = firstSegment(literal[1]);
    return segment === '' || known.has(segment) ? null : `goto(${arg}) opens a segment no route knows: /${segment}`;
  }
  const ident = arg.match(/^`\$\{([A-Za-z_]\w*)\}|^([A-Za-z_]\w*)/);
  if (!ident) return `goto(${arg}) is not a path the map can read`;
  const name = ident[1] ?? ident[2];
  const holds = (value) => {
    const segment = firstSegment(value);
    if (segment !== null) return segment === '' || known.has(segment);
    const inner = value.match(/^\$\{([A-Za-z_]\w*)\}/)?.[1];
    return inner !== undefined && inner !== name && declared.constants.has(inner) && holds(declared.constants.get(inner));
  };
  if (declared.constants.has(name) && holds(declared.constants.get(name))) return null;
  const body = declared.functions.get(name);
  if (body !== undefined && (routeLiterals(body, known).length > 0 || /`\$\{[A-Z_]+\}\//.test(body))) return null;
  const before = textOf(file).slice(Math.max(0, at - 2500), at);
  if (new RegExp(`[(,]\\s*${name}\\s*\\??\\s*:`).test(before)) return null;
  const text = textOf(file);
  // A loop variable over literal paths (the literals themselves are route literals of the file) and a path read back from the page.
  if (new RegExp(`\\bfor\\s*\\(\\s*(?:const|let)\\s+${name}\\s+of\\b`).test(text)) return null;
  if (new RegExp(`\\b${name}\\s*=\\s*(?:await\\s+)?(?:new URL\\()?\\w*\\.?url\\(\\)`).test(text)) return null;
  return `goto(${arg}): ${name} does not resolve to a route`;
}

/** The areas.json entries that apply to a spec (its stem, or a prefix that ends with a dot), merged. */
export function entryOf(spec) {
  const stem = posix.basename(spec).replace(/\.spec\.ts$/, '');
  const merged = { areas: [], modules: [], all: false, matched: [] };
  for (const [key, entry] of Object.entries(config().specs ?? {})) {
    if (key.endsWith('.') ? stem.startsWith(key) : stem === key) {
      merged.areas.push(...(entry.areas ?? []));
      merged.modules.push(...(entry.modules ?? []));
      merged.all ||= entry.all === true;
      merged.matched.push(key);
    }
  }
  return merged;
}

const isSmoke = (spec) => (config().smoke ?? []).includes(posix.basename(spec).replace(/\.spec\.ts$/, ''));

let tagCache;
/** The @bba/api tags the files under the given web projects import. */
function apiTagsOf(prefixes) {
  tagCache ??= new Map();
  const key = prefixes.join('|');
  if (!tagCache.has(key)) {
    const tags = new Map();
    for (const path of repoFiles()) {
      if (!prefixes.some((prefix) => path.startsWith(prefix)) || !/\.ts$/.test(path) || unitOf(path) === null) continue;
      for (const found of textOf(path).matchAll(/@bba\/api\/([a-z]+)/g)) if (!tags.has(found[1])) tags.set(found[1], path);
    }
    tagCache.set(key, tags);
  }
  return tagCache.get(key);
}

const baseCache = new Map();

/**
 * What does not depend on the footprints: the spec's files, its areas, the problems of the map, and the modules the static derivation
 * reaches (`staticSeeds`: the api tags of its areas, the /api/v1 paths of its code, areas.json).
 */
function analyseBase(spec) {
  if (baseCache.has(spec)) return baseCache.get(spec);
  const table = moduleTable();
  const features = table.features;
  const issues = [];
  const notes = [];
  const file = `web/${spec}`;
  const entry = entryOf(spec);
  const closure = importClosure(file, issues);
  const known = new Set(routes().keys());
  const declared = declarations(closure);
  const allInputs = isSmoke(spec) || entry.all;

  // Areas.
  const areas = new Map();
  const addArea = (name, via) => {
    if (!areas.has(name)) areas.set(name, via);
  };
  const dirs = areaDirs();
  const unresolved = [];
  for (const path of closure) {
    if (!SOURCE.test(path)) continue;
    const text = textOf(path);
    for (const segment of new Set(routeLiterals(text, known))) {
      const area = routes().get(segment);
      if (area) addArea(area, `route /${segment} in ${posix.basename(path)}`);
    }
    for (const found of text.matchAll(/\b(?:openMenuEntry|expectCurrentEntry)\(\s*[\w.]+\s*,\s*'([\w-]+)'/g)) {
      const segment = menuRoutes().get(found[1]);
      if (segment === undefined) unresolved.push(`menu entry '${found[1]}' is in no *.menu.ts or rail.ts`);
      else if (routes().get(segment)) addArea(routes().get(segment), `menu entry ${found[1]} in ${posix.basename(path)}`);
    }
    for (const { arg, at } of gotoArguments(text)) {
      const problem = gotoProblem(arg, at, path, known, declared);
      if (problem) unresolved.push(`${posix.basename(path)}: ${problem}`);
    }
  }
  for (const name of entry.areas) addArea(name, `areas.json ${entry.matched.join(', ')}`);
  const covered = entry.matched.length > 0 || allInputs;
  if (unresolved.length > 0 && !covered) issues.push(...unresolved.map((message) => `no areas.json entry covers: ${message}`));
  // A spec that opens only the shell's own pages (sign-in, "Mi cuenta", the emailed-link pages) names such a route in its own file.
  const shellOnly = routeLiterals(textOf(file), known).some((segment) => !routes().get(segment));
  if (areas.size === 0 && !covered && !shellOnly) issues.push('no area derived (no route literal) and no areas.json entry');

  // The modules of the static derivation.
  const staticSeeds = new Map();
  const addModule = (target, name, via) => {
    if (!features.includes(name)) {
      issues.push(`module ${name} (${via}) is not a feature module of the table`);
      return;
    }
    if (!target.has(name)) target.set(name, via);
  };
  const addTag = (tag, via) => {
    const found = modulesOfTag(tag);
    if (found === null) issues.push(`api tag ${tag} (${via}) is in no Prefixes cell of the table`);
    else for (const name of found) addModule(staticSeeds, name, via);
  };
  for (const area of areas.keys()) {
    if (!dirs.includes(area)) {
      issues.push(`area ${area} does not exist`);
      continue;
    }
    for (const [tag] of apiTagsOf([`web/projects/areas/${area}/`])) addTag(tag, `api tag ${tag} of area ${area}`);
  }
  let dynamicApi = false;
  for (const path of closure) {
    if (!SOURCE.test(path)) continue;
    for (const found of textOf(path).matchAll(/\/api\/v1(?:\/(?:\$\{[^}]*\}|[^'"`\s?#$])*)?/g)) {
      const tags = tagsOfApiLiteral(found[0]);
      if (tags === null) {
        if (/^\/api\/v1\/?$/.test(found[0]) === false) dynamicApi = true;
        continue;
      }
      if (tags.size === 0) notes.push(`${found[0]} in ${posix.basename(path)} matches no openapi path`);
      for (const tag of tags) addTag(tag, `direct call ${found[0].replace(/\$\{[^}]*\}/g, '*')} in ${posix.basename(path)}`);
    }
  }
  const declared_ = new Map();
  for (const name of entry.modules) addModule(declared_, name, `areas.json ${entry.matched.join(', ')}`);
  if (dynamicApi) notes.push('a /api/v1/${..} call whose first segment is dynamic: its module comes from areas.json only');

  const everything = allInputs || issues.length > 0;
  const result = {
    spec,
    closure,
    areas,
    staticSeeds,
    declaredModules: declared_,
    issues,
    notes,
    unresolved,
    covered,
    everything,
    smoke: allInputs,
    fixtures: closure.some((path) => /fixtures/.test(textOf(path)) && SOURCE.test(path)),
    dirs
  };
  baseCache.set(spec, result);
  return result;
}

// -------------------------------------------------------------------------------------------------------------------- footprint

const AMBIENT_MIN_SPECS = 20;
const AMBIENT_SHARE = 0.9;

let footprintLoaded;
/** The recorded footprints: spec -> { specPart, ops, unknown, requests }, from the footprint file. */
export function loadFootprints() {
  footprintLoaded ??= readJson(FOOTPRINT, {});
  return footprintLoaded;
}

const ambientCache = new WeakMap();
/**
 * The operations (`GET /api/v1/...`) that nearly every footprinted spec calls (the shell's own calls at sign-in and on every page): they
 * say nothing about the spec, and a change behind one is caught by the smoke set, which runs after any change. Empty until
 * AMBIENT_MIN_SPECS specs have a footprint, and off with areas.json `"ambient": false`.
 */
export function ambientOps(footprints) {
  if (!ambientCache.has(footprints)) {
    const entries = Object.values(footprints);
    const ambient = new Set();
    if (config().ambient !== false && entries.length >= AMBIENT_MIN_SPECS) {
      const counts = new Map();
      for (const entry of entries) for (const op of entry.ops ?? []) counts.set(op, (counts.get(op) ?? 0) + 1);
      for (const [op, count] of counts) if (count >= entries.length * AMBIENT_SHARE) ambient.add(op);
    }
    ambientCache.set(footprints, ambient);
  }
  return ambientCache.get(footprints);
}

/** The modules of a spec's footprint (its calls less the ambient ones), or null when it has none. */
function footprintSeeds(spec, footprints) {
  const entry = footprints[spec];
  if (!entry) return null;
  const ambient = ambientOps(footprints);
  const seeds = new Map();
  const tags = new Map();
  let dropped = 0;
  for (const op of entry.ops ?? []) {
    if (ambient.has(op)) {
      dropped++;
      continue;
    }
    for (const tag of tagsOfOperation(op) ?? []) if (!tags.has(tag)) tags.set(tag, op);
    for (const tag of tagsOfOperation(op) ?? [])
      for (const name of modulesOfTag(tag) ?? []) if (!seeds.has(name)) seeds.set(name, `footprint ${op}`);
  }
  return { seeds, tags, dropped, calls: (entry.ops ?? []).length, unknown: entry.unknown ?? [] };
}

/** The footprints of a run: `report` is Playwright's JSON report, `log` the lines of serve-dist's BBA_E2E_API_LOG. */
export function joinFootprints(report, log) {
  const rootDir = report.config?.rootDir ?? join(WEB, 'e2e');
  const intervals = [];
  const visit = (suite) => {
    for (const spec of suite.specs ?? []) {
      const file = spec.file ?? suite.file;
      if (!file) continue;
      const path = rel(resolve(rootDir, file)).replace(/^web\//, '');
      for (const test of spec.tests ?? []) {
        for (const result of test.results ?? []) {
          const start = Date.parse(result.startTime);
          if (Number.isFinite(start)) intervals.push({ start, end: start + (result.duration ?? 0), spec: path });
        }
      }
    }
    for (const child of suite.suites ?? []) visit(child);
  };
  for (const suite of report.suites ?? []) visit(suite);
  intervals.sort((a, b) => a.start - b.start);
  const found = new Map();
  for (const line of String(log).split('\n')) {
    const match = line.match(/^(\d+) ([A-Z]+) (\S+)$/);
    if (!match) continue;
    const at = Number(match[1]);
    // The last test that started at or before the request, if it was still running.
    let low = 0;
    let high = intervals.length - 1;
    let hit = -1;
    while (low <= high) {
      const middle = (low + high) >> 1;
      if (intervals[middle].start <= at) {
        hit = middle;
        low = middle + 1;
      } else high = middle - 1;
    }
    if (hit < 0 || intervals[hit].end < at) continue;
    const spec = intervals[hit].spec;
    if (!found.has(spec)) found.set(spec, { ops: new Set(), unknown: new Set(), requests: 0 });
    const entry = found.get(spec);
    entry.requests++;
    const path = match[3].split('?')[0];
    const operation = matchOperation(match[2], path);
    if (operation) entry.ops.add(operation.op);
    else entry.unknown.add(`${match[2]} ${path.replace(/\/\d[\w-]*(?=\/|$)/g, '/{n}')}`);
  }
  return found;
}

const composeCache = new WeakMap();

/**
 * Everything the map derives for one spec (a path relative to web/, `e2e/x.spec.ts`): its files, areas, modules (each with how it was
 * reached), the units of its inputs per part, the problems that make the check fail, and whether it takes every input. Its backend
 * modules start from its footprint (what it really called, from an earlier passing run) and else from the static derivation, then
 * close over the table's downward edges and the upward implementations.
 */
export function analyse(spec, footprints = loadFootprints()) {
  if (!composeCache.has(footprints)) composeCache.set(footprints, new Map());
  const cache = composeCache.get(footprints);
  if (cache.has(spec)) return cache.get(spec);
  const table = moduleTable();
  const features = table.features;
  const base = analyseBase(spec);
  const modules = new Map();
  const areas = new Map(base.areas);
  const fromFootprint = footprintSeeds(spec, footprints);
  let source = 'static';
  if (fromFootprint) {
    source = 'footprint';
    for (const [name, via] of fromFootprint.seeds) modules.set(name, via);
    if (fromFootprint.unknown.length > 0) {
      for (const name of features) if (!modules.has(name)) modules.set(name, `footprint: unknown path ${fromFootprint.unknown[0]}`);
    }
  } else {
    for (const [name, via] of base.staticSeeds) modules.set(name, via);
  }
  for (const [name, via] of base.declaredModules) if (!modules.has(name)) modules.set(name, via);
  if (base.everything)
    for (const name of features) if (!modules.has(name)) modules.set(name, base.smoke ? 'smoke / all' : 'unmapped: every input');
  // Close over downward edges and upward implementations (areas.json "upward"):
  //   usage (the default)  an implementer of an interface of a module the spec reaches is added only when the spec's footprint has an
  //                        operation whose tag is a use-case prefix whose code USES that interface (interfaceUsage): the period close
  //                        runs the PeriodCloseChecks, a plain account list does not. A spec with no footprint takes "seeds".
  //   seeds                adds the implementers of the interfaces of the modules the spec reaches itself (its footprint, or its api
  //                        tags, direct calls and areas.json), once, and does not follow the modules it only reaches downward.
  //   closure              both edges to a fixpoint, so an implementer's own closure comes in too.
  const edges = upwardEdges();
  const seeds = new Set(modules.keys());
  const mode = process.env['BBA_E2E_UPWARD'] ?? config().upward ?? 'usage';
  const fromClosure = mode === 'closure';
  const byUsage = mode === 'usage' && source === 'footprint';
  const downward = () => {
    for (let changed = true; changed;) {
      changed = false;
      for (const name of [...modules.keys()]) {
        for (const dep of table.modules.get(name).deps) {
          if (features.includes(dep) && !modules.has(dep)) {
            modules.set(dep, `downward from ${name}`);
            changed = true;
          }
        }
      }
    }
  };
  downward();
  if (byUsage) {
    const usage = interfaceUsage();
    for (const edge of edges) {
      if (modules.has(edge.implementer)) continue;
      const used = usage.get(`${edge.declarer}|${edge.iface}`);
      const tag = used ? [...used.tags].find((candidate) => fromFootprint.tags.has(candidate)) : undefined;
      if (tag) {
        modules.set(
          edge.implementer,
          `upward: implements ${edge.iface} of ${edge.declarer}, used by prefix ${tag}, called through ${fromFootprint.tags.get(tag)}`
        );
      }
    }
  } else {
    for (let changed = true; changed;) {
      changed = false;
      for (const edge of edges) {
        if ((fromClosure ? modules.has(edge.declarer) : seeds.has(edge.declarer)) && !modules.has(edge.implementer)) {
          modules.set(edge.implementer, `upward: implements ${edge.iface} of ${edge.declarer}`);
          changed = true;
        }
      }
      if (changed && fromClosure) downward();
      if (!fromClosure) break;
    }
  }
  if (base.everything)
    for (const dir of base.dirs) if (!areas.has(dir)) areas.set(dir, base.smoke ? 'smoke / all' : 'unmapped: every input');

  // Units per part.
  const units = {
    spec: base.closure.map(unitOf).filter(Boolean),
    global: ['global'],
    'shared-web': ['shared-web'],
    areas: [...areas.keys()].map((name) => `area:${name}`),
    backend: ['backend-shared', ...[...modules.keys()].map((name) => `mod:${name}`)],
    db: ['db-shared']
  };
  if (base.fixtures || base.everything) units.spec.push('fixtures');
  for (const [prefix, owners] of table.prefixModules) {
    if ([...owners].some((name) => modules.has(name))) units.db.push(`mig:${prefix}`);
  }
  for (const part of PARTS) units[part] = [...new Set(units[part])].sort();
  const result = { ...base, areas, modules, units, source, footprint: fromFootprint, seeds: [...seeds] };
  cache.set(spec, result);
  return result;
}

/** The spec files, relative to web/, sorted. */
export function specFiles() {
  return repoFiles()
    .filter((path) => /^web\/e2e\/[^/]+\.spec\.ts$/.test(path))
    .map((path) => path.slice(4));
}

/** inputsOf(spec): the units of every part. */
export const inputsOf = (spec, footprints = loadFootprints()) => analyse(spec, footprints).units;

/** The parts' hashes and the key of a spec, from the current files. */
export function keyOf(spec, { hashes = unitHashes(), footprints = loadFootprints() } = {}) {
  const units = analyse(spec, footprints).units;
  const parts = Object.fromEntries(PARTS.map((part) => [part, partHash(units[part], hashes)]));
  return { key: sha(PARTS.map((part) => `${part}:${parts[part]}`).join('\n')), parts };
}

/** The specs whose inputs contain any of the changed repo-relative paths; spec files themselves are no input of the other specs. */
export function affectedBy(changedPaths, { ignoreSpecFiles = false } = {}) {
  const units = new Set();
  for (const path of changedPaths) {
    if (ignoreSpecFiles && /^web\/e2e\/[^/]+\.spec\.ts$/.test(path)) continue;
    const unit = unitOf(path);
    if (unit) units.add(unit);
  }
  if (units.size === 0) return [];
  return specFiles().filter((spec) => {
    const inputs = analyse(spec).units;
    return PARTS.some((part) => inputs[part].some((unit) => units.has(unit)));
  });
}

// ------------------------------------------------------------------------------------------------------------------------ check

/** The problems of the map: a list of messages; empty when the map is complete. */
export function check() {
  const problems = [];
  const table = moduleTable();
  const dirs = areaDirs();
  const cfg = config();
  const specs = specFiles();
  for (const [key, entry] of Object.entries(cfg.specs ?? {})) {
    for (const area of entry.areas ?? []) if (!dirs.includes(area)) problems.push(`areas.json "${key}": area "${area}" does not exist`);
    for (const name of entry.modules ?? [])
      if (!table.features.includes(name)) problems.push(`areas.json "${key}": module "${name}" does not exist`);
    const stems = specs.map((spec) => posix.basename(spec).replace(/\.spec\.ts$/, ''));
    if (!stems.some((stem) => (key.endsWith('.') ? stem.startsWith(key) : stem === key)))
      problems.push(`areas.json "${key}" matches no spec`);
  }
  for (const stem of cfg.smoke ?? []) {
    if (!specs.some((spec) => spec.endsWith(`/${stem}.spec.ts`))) problems.push(`areas.json smoke: "${stem}" is no spec`);
  }
  for (const [prefix, names] of Object.entries(cfg.migrationPrefixModules ?? {})) {
    for (const name of names)
      if (!table.features.includes(name)) problems.push(`areas.json migrationPrefixModules "${prefix}": module "${name}" does not exist`);
  }
  for (const edge of upwardEdges()) {
    if (!table.features.includes(edge.declarer) || !table.features.includes(edge.implementer)) {
      problems.push(`upward edge ${edge.iface}: ${edge.declarer} -> ${edge.implementer} names a missing module (${edge.file})`);
    }
  }
  for (const prefix of unknownMigrationPrefixes()) {
    problems.push(`migration prefix "${prefix}" is in no Prefixes cell and not in areas.json migrationPrefixesForAll`);
  }
  for (const spec of specs) for (const issue of analyse(spec).issues) problems.push(`${spec}: ${issue}`);
  return problems;
}

/** Migration prefixes that no module owns and areas.json does not list for all specs. */
export function unknownMigrationPrefixes() {
  const table = moduleTable();
  const listed = new Set([...table.prefixModules.keys(), ...table.basePrefixes, ...(config().migrationPrefixesForAll ?? [])]);
  return [
    ...new Set(
      repoFiles()
        .map(migrationPrefix)
        .filter((prefix) => prefix && !listed.has(prefix))
    )
  ].sort();
}

// ------------------------------------------------------------------------------------------------------------------ ledger io

function readJson(path, fallback) {
  try {
    return JSON.parse(readFileSync(path, 'utf8'));
  } catch {
    return fallback;
  }
}

function writeJson(path, value) {
  mkdirSync(dirname(path), { recursive: true });
  writeFileSync(`${path}.tmp`, `${JSON.stringify(value, null, 1)}\n`);
  renameSync(`${path}.tmp`, path);
}

/** Selects the specs to run: all, or those whose current key is not in the ledger. */
export function select({ all = false, ledger = readJson(LEDGER, {}) } = {}) {
  const specs = specFiles();
  const keys = {};
  const selected = [];
  for (const spec of specs) {
    keys[spec] = keyOf(spec);
    if (all || ledger[spec]?.key !== keys[spec].key) selected.push(spec);
  }
  return { specs, keys, selected, smoke: selected.filter(isSmoke).length, unchanged: specs.length - selected.length };
}

/**
 * The specs of a Playwright JSON report whose every test passed or was skipped by the spec itself (a test with no result, one cut
 * short by an interrupt or a first-failure stop, and a flaky one do not count); nothing at all when the run reported errors.
 */
export function passedSpecs(report) {
  if (!report || !Array.isArray(report.suites) || !report.stats || (report.errors ?? []).length > 0) return [];
  const rootDir = report.config?.rootDir ?? join(WEB, 'e2e');
  const state = new Map();
  const visit = (suite) => {
    const file = suite.file ? rel(resolve(rootDir, suite.file)) : null;
    for (const spec of suite.specs ?? []) {
      const path = spec.file ? rel(resolve(rootDir, spec.file)) : file;
      if (!path) continue;
      const ok = spec.tests.length > 0 && spec.tests.every((test) => isOk(test));
      state.set(path, (state.get(path) ?? true) && ok);
    }
    for (const child of suite.suites ?? []) visit(child);
  };
  for (const suite of report.suites) visit(suite);
  return [...state]
    .filter(([, ok]) => ok)
    .map(([path]) => path.replace(/^web\//, ''))
    .sort();
}

function isOk(test) {
  if (test.status === 'expected') return true;
  if (test.status !== 'skipped') return false;
  const results = test.results ?? [];
  if (results.length > 0) return results.every((result) => result.status === 'skipped');
  return (test.annotations ?? []).some((annotation) => annotation.type === 'skip' || annotation.type === 'fixme');
}

/**
 * Records, for the selected specs that passed in full: their pending keys in the ledger (recomputed with the footprints this run
 * brings, from the unit hashes of the moment of the selection, so the next selection finds the same key) and their footprints
 * (joined from `log` to `report`). A failing spec updates neither: a test cut short by its failure would leave out calls it makes
 * when it passes. A spec whose files changed since its footprint was taken starts a new footprint, else the two are merged.
 */
export function record({ pending, report, log = '', filtered = false, exitCode }) {
  const none = (reason) => ({ recorded: 0, footprints: 0, unknownSpecs: 0, reason });
  if (filtered) return none('the run was filtered (grep or file:line)');
  if (exitCode !== undefined && ![0, 1].includes(exitCode)) return none(`Playwright exited with ${exitCode} (not a test result)`);
  if (!pending || !pending.keys) return none('no pending keys');
  const passed = new Set(passedSpecs(report));
  const selected = new Set(pending.selected ?? []);
  const done = [...passed].filter((spec) => selected.has(spec) && pending.keys[spec]);
  if (done.length === 0) return none('no selected spec passed in the report');

  const footprints = structuredClone(readJson(FOOTPRINT, {}));
  const joined = log ? joinFootprints(report, log) : new Map();
  let withFootprint = 0;
  let unknownSpecs = 0;
  for (const spec of done) {
    const run = joined.get(spec);
    if (!run || run.requests === 0) continue;
    const specPart = pending.keys[spec].parts?.spec;
    const old = footprints[spec]?.specPart === specPart ? footprints[spec] : null;
    const ops = new Set([...(old?.ops ?? []), ...run.ops]);
    const unknown = new Set([...(old?.unknown ?? []), ...run.unknown]);
    footprints[spec] = {
      specPart,
      ops: [...ops].sort(),
      unknown: [...unknown].sort(),
      requests: run.requests,
      recordedAt: new Date().toISOString()
    };
    withFootprint++;
    if (unknown.size > 0) unknownSpecs++;
  }
  if (withFootprint > 0) writeJson(FOOTPRINT, footprints);

  const ledger = readJson(LEDGER, {});
  const hashes = pending.hashes ? new Map(Object.entries(pending.hashes)) : null;
  for (const spec of done) ledger[spec] = hashes ? keyOf(spec, { hashes, footprints }) : pending.keys[spec];
  writeJson(LEDGER, ledger);
  return { recorded: done.length, footprints: withFootprint, unknownSpecs, reason: '' };
}

// -------------------------------------------------------------------------------------------------------------------- backtest

/** Past commits that edited specs and other files: did the non-spec files select every spec the commit edited? */
export function backtest(last = 40, individual = false) {
  // The commits of main's first-parent line (a merge against its first parent), or every non-merge commit of every branch.
  const commits = git(['log', individual ? '--no-merges' : '--first-parent', '--format=%H', '-n', '600', '--', 'web/e2e/*.spec.ts'])
    .split('\n')
    .filter(Boolean);
  const current = new Set(specFiles());
  const rows = [];
  let docsOnly = 0;
  for (const commit of commits) {
    if (rows.length + docsOnly >= last) break;
    const files = git(['diff', '--name-only', '--no-renames', `${commit}^1`, commit])
      .split('\n')
      .filter(Boolean);
    const edited = files.filter((path) => /^web\/e2e\/[^/]+\.spec\.ts$/.test(path));
    const others = files.filter((path) => !edited.includes(path));
    if (others.length === 0) continue;
    const units = new Set(others.map(unitOf).filter(Boolean));
    if (units.size === 0) {
      docsOnly++;
      continue;
    }
    const selected = new Set(affectedBy(others, { ignoreSpecFiles: true }));
    const gone = edited.map((path) => path.slice(4)).filter((spec) => !current.has(spec));
    const misses = edited.map((path) => path.slice(4)).filter((spec) => current.has(spec) && !selected.has(spec));
    const shared = [...units].some((unit) => ['global', 'shared-web', 'db-shared', 'backend-shared'].includes(unit));
    rows.push({
      commit: commit.slice(0, 8),
      subject: git(['log', '-1', '--format=%s', commit]).trim(),
      edited: edited.length,
      gone,
      misses,
      selected: selected.size,
      shared,
      units: [...units]
    });
  }
  return { rows, docsOnly, total: current.size };
}

// ------------------------------------------------------------------------------------------------------------------------- CLI

function option(args, name) {
  const at = args.indexOf(name);
  return at >= 0 ? args[at + 1] : undefined;
}

function main(argv) {
  const [command, ...args] = argv;
  if (command === 'select') {
    const result = select({ all: args.includes('--all') });
    writeJson(option(args, '--pending') ?? DEFAULT_PENDING, {
      createdAt: new Date().toISOString(),
      all: args.includes('--all'),
      selected: result.selected,
      keys: result.keys,
      hashes: Object.fromEntries(unitHashes())
    });
    if (result.selected.length > 0) process.stdout.write(`${result.selected.join('\n')}\n`);
    console.error(
      `e2e-affected: ${result.selected.length} of ${result.specs.length} spec files selected (${result.unchanged} unchanged since they last passed; smoke ${result.smoke})`
    );
    const footprinted = result.specs.filter((spec) => analyse(spec).source === 'footprint').length;
    console.error(
      `e2e-affected: backend modules from a footprint for ${footprinted} spec files, from the static derivation for ${result.specs.length - footprinted}`
    );
    return 0;
  }
  if (command === 'record') {
    const pendingFile = option(args, '--pending') ?? DEFAULT_PENDING;
    const reportFile = option(args, '--report');
    if (!reportFile) throw new Error('record needs --report <json>');
    const code = option(args, '--exit-code');
    const logFile = option(args, '--log');
    const done = record({
      pending: readJson(pendingFile, null),
      report: readJson(reportFile, null),
      log: logFile && existsSync(logFile) ? readFileSync(logFile, 'utf8') : '',
      filtered: args.includes('--filtered'),
      exitCode: code === undefined ? undefined : Number(code)
    });
    console.error(
      `e2e-affected: recorded ${done.recorded} spec file${done.recorded === 1 ? '' : 's'}${done.reason ? ` (${done.reason})` : ''}` +
        (done.recorded > 0
          ? `; footprints refreshed for ${done.footprints}${done.unknownSpecs > 0 ? `, ${done.unknownSpecs} with paths unknown to openapi.json (they count as calling every module)` : ''}`
          : '')
    );
    return 0;
  }
  if (command === 'check') {
    const problems = check();
    for (const problem of problems) console.error(`e2e-affected check: ${problem}`);
    console.error(
      problems.length === 0
        ? `e2e-affected check: the map is complete (${specFiles().length} specs)`
        : `e2e-affected check: ${problems.length} problem(s)`
    );
    return problems.length === 0 ? 0 : 1;
  }
  if (command === 'explain') return explain(args);
  if (command === 'changed') {
    const from = option(args, '--from');
    if (!from) throw new Error('changed needs --from <rev>');
    const files = git(['diff', '--name-only', '--no-renames', `${from}..${option(args, '--to') ?? 'HEAD'}`])
      .split('\n')
      .filter(Boolean);
    const selected = affectedBy(files, { ignoreSpecFiles: true });
    if (selected.length > 0) process.stdout.write(`${selected.join('\n')}\n`);
    console.error(`e2e-affected: ${selected.length} of ${specFiles().length} spec files`);
    return 0;
  }
  if (command === 'backtest') return printBacktest(Number(option(args, '--last') ?? 40), args.includes('--individual'));
  console.error('usage: e2e-affected.mjs select|record|explain|changed|check|backtest (see the header of this file)');
  return 2;
}

function explain(args) {
  const upward = upwardEdges();
  console.log('upward implementations (declarer <- implementer: interface):');
  for (const edge of upward) console.log(`  ${edge.declarer} <- ${edge.implementer}: ${edge.iface}  (${posixName(edge.file)})`);
  const ledger = readJson(LEDGER, {});
  const wanted = args.filter((arg) => !arg.startsWith('--'));
  const specs = specFiles().filter((spec) => wanted.length === 0 || wanted.some((name) => spec.includes(name)));
  if (wanted.length === 0) return 0;
  for (const spec of specs) {
    const info = analyse(spec);
    const now = keyOf(spec);
    const before = ledger[spec];
    console.log(
      `\n${spec}${info.smoke ? '  [smoke: every input]' : ''}${info.everything && !info.smoke ? '  [unmapped: every input]' : ''}`
    );
    console.log(`  areas:   ${[...info.areas].map(([name, via]) => `${name} (${via})`).join('; ') || '-'}`);
    const fp = info.footprint;
    console.log(
      `  modules: from ${info.source === 'footprint' ? `the footprint (${fp.calls} operations, ${fp.dropped} ambient dropped${fp.unknown.length > 0 ? `, ${fp.unknown.length} unknown paths: every module` : ''})` : 'the static derivation (no footprint yet)'}`
    );
    for (const [name, via] of info.modules) console.log(`    ${name}: ${via}`);
    for (const note of info.notes) console.log(`  note: ${note}`);
    for (const issue of info.issues) console.log(`  PROBLEM: ${issue}`);
    if (!before) console.log('  ledger:  never recorded: selected');
    else if (before.key === now.key) console.log('  ledger:  unchanged since it last passed: skipped');
    else
      console.log(
        `  ledger:  selected; changed parts: ${PARTS.filter((part) => before.parts?.[part] !== now.parts[part]).join(', ') || '(key only)'}`
      );
  }
  return 0;
}

const posixName = (path) => path.split('/').slice(-1)[0];

function printBacktest(last, individual) {
  const { rows, docsOnly, total } = backtest(last, individual);
  let misses = 0;
  for (const row of rows) {
    misses += row.misses.length;
    console.log(
      `${row.commit} ${String(row.selected).padStart(3)}/${total} ${row.shared ? 'shared ' : 'own    '} ${row.subject.slice(0, 90)}`
    );
    for (const spec of row.misses) console.log(`    MISS ${spec}  (units of the commit: ${row.units.join(', ')})`);
    for (const spec of row.gone) console.log(`    gone ${spec} (no longer exists)`);
  }
  const fractions = rows.map((row) => row.selected / total).sort((a, b) => a - b);
  const mean = (list) => (list.length === 0 ? 0 : list.reduce((sum, value) => sum + value, 0) / list.length);
  const own = rows.filter((row) => !row.shared).map((row) => row.selected / total);
  console.log(
    `\ncommits checked ${rows.length} (+${docsOnly} with no code inputs), misses ${misses}; selected: mean ${(mean(fractions) * 100).toFixed(1)}%, median ${((fractions[Math.floor(fractions.length / 2)] ?? 0) * 100).toFixed(1)}%, mean without shared-input commits ${(mean(own) * 100).toFixed(1)}% (${own.length} commits)`
  );
  return misses === 0 ? 0 : 1;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    process.exitCode = main(process.argv.slice(2));
  } catch (error) {
    console.error(`e2e-affected: ${error.message}`);
    process.exitCode = 2;
  }
}
