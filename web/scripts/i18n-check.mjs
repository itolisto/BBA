// Checks the translation catalogues (web/CLAUDE.md, i18n).
//   node scripts/i18n-check.mjs
//
//   1. Every namespace file holds its keys under its own name: projects/<core|ui|widgets|web>/i18n/<lang>.json under "core", "ui",
//      "widgets", "web"; projects/areas/<area>/i18n/<lang>.json under "<area>".
//   2. Every error code and field error code in ../backend/ERROR_CODES.md has a translation (core.errors.<CODE>,
//      core.fieldErrors.<CODE>), and so do the web's own codes (CLIENT_ERROR_CODES in core). A code without one is a bug.
//   3. Every literal translation key in the code ('ledger.card.save', "web.signIn.title") exists. Keys built at run time
//      ('auth.tabs.title.' + x, `ledger.family.${family}`) cannot be checked whole; their prefix (without the last dot) must be an
//      object in the catalogue (a typo in the prefix would show raw keys for every value).
//   4. Every language has the same keys (Spanish only for now).
//   5. Every permission code in ../backend/PERMISSIONS.md has a label: its resource in auth.resources.<resource> and its action in
//      auth.actions.<action> (the profile screens write "Resource: Action"; without them they show the raw code).
// Exit code 1 lists every problem. The cross-directory inputs are backend/ERROR_CODES.md and backend/PERMISSIONS.md (ADR-0013).
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const REGISTRY = join(ROOT, '..', 'backend', 'ERROR_CODES.md');
const PERMISSIONS = join(ROOT, '..', 'backend', 'PERMISSIONS.md');
const problems = [];

function namespaceDirs() {
  const dirs = ['core', 'ui', 'widgets', 'web'].map((name) => ({ name, dir: join(ROOT, 'projects', name, 'i18n') }));
  const areas = join(ROOT, 'projects', 'areas');
  for (const area of readdirSync(areas)) {
    const dir = join(areas, area, 'i18n');
    if (existsSync(dir)) dirs.push({ name: area, dir });
  }
  return dirs;
}

function leaves(object, prefix = '') {
  const keys = [];
  for (const [key, value] of Object.entries(object)) {
    const path = prefix ? `${prefix}.${key}` : key;
    if (value !== null && typeof value === 'object') keys.push(...leaves(value, path));
    else if (typeof value === 'string' && value.trim()) keys.push(path);
    else problems.push(`empty or non-text translation: ${path}`);
  }
  return keys;
}

// 1 and 4: load every catalogue, per language.
const byLanguage = new Map();
for (const { name, dir } of namespaceDirs()) {
  for (const file of readdirSync(dir).filter((entry) => entry.endsWith('.json'))) {
    const lang = file.replace(/\.json$/, '');
    const catalogue = JSON.parse(readFileSync(join(dir, file), 'utf8'));
    const top = Object.keys(catalogue);
    if (top.length !== 1 || top[0] !== name)
      problems.push(`${relative(ROOT, join(dir, file))}: keys must sit under "${name}" only, found ${top.join(', ')}`);
    const keys = byLanguage.get(lang) ?? new Set();
    for (const key of leaves(catalogue)) keys.add(key);
    byLanguage.set(lang, keys);
  }
}
const spanish = byLanguage.get('es') ?? new Set();
// The merged Spanish catalogue as a tree, to resolve the prefixes of keys built at run time (check 3).
const spanishTree = {};
for (const { name, dir } of namespaceDirs()) {
  const file = join(dir, 'es.json');
  if (existsSync(file)) Object.assign(spanishTree, JSON.parse(readFileSync(file, 'utf8')));
}
const isObjectAt = (path) => {
  let node = spanishTree;
  for (const part of path.split('.')) {
    if (node === null || typeof node !== 'object' || !Object.hasOwn(node, part)) return false;
    node = node[part];
  }
  return node !== null && typeof node === 'object';
};
for (const [lang, keys] of byLanguage) {
  for (const key of spanish) if (!keys.has(key)) problems.push(`${lang}: missing ${key}`);
  for (const key of keys) if (!spanish.has(key)) problems.push(`es: missing ${key} (present in ${lang})`);
}

// 2: the registry of the API's codes.
const registry = readFileSync(REGISTRY, 'utf8');
const section = (heading) => {
  const start = registry.indexOf(`\n## ${heading}`);
  if (start < 0) throw new Error(`ERROR_CODES.md has no "## ${heading}" section`);
  const end = registry.indexOf('\n## ', start + 1);
  return registry.slice(start, end < 0 ? undefined : end);
};
const codesIn = (text) => [...text.matchAll(/^\| `([A-Z][A-Z0-9_]+)` \|/gm)].map((match) => match[1]);
const errorCodes = codesIn(section('Error codes'));
const fieldCodes = codesIn(section('Field error codes'));
if (errorCodes.length === 0 || fieldCodes.length === 0)
  problems.push('no codes read from backend/ERROR_CODES.md: has its table layout changed?');
const clientCodes = [
  ...readFileSync(join(ROOT, 'projects/core/src/lib/errors/api-error.ts'), 'utf8').matchAll(/CLIENT_ERROR_CODES = \[([^\]]*)\]/g)
].flatMap((match) => [...match[1].matchAll(/'([A-Z_]+)'/g)].map((code) => code[1]));
for (const code of [...errorCodes, ...clientCodes])
  if (!spanish.has(`core.errors.${code}`)) problems.push(`no translation for error code ${code} (core.errors.${code})`);
for (const code of fieldCodes)
  if (!spanish.has(`core.fieldErrors.${code}`)) problems.push(`no translation for field error code ${code} (core.fieldErrors.${code})`);

// 5: the permission codes of the registry have their labels.
const permissionsText = readFileSync(PERMISSIONS, 'utf8');
const codesStart = permissionsText.indexOf('\n## Codes');
const codesEnd = permissionsText.indexOf('\n## Seeded profiles');
const permissionCodes = [...permissionsText.slice(codesStart, codesEnd).matchAll(/^\| `([a-z][a-z0-9_]*)\.([a-z][a-z0-9_]*)` \|/gm)];
if (codesStart < 0 || codesEnd < 0 || permissionCodes.length === 0)
  problems.push('no permission codes read from backend/PERMISSIONS.md: has its layout changed?');
for (const [, resource, action] of permissionCodes) {
  if (!spanish.has(`auth.resources.${resource}`))
    problems.push(`no label for the resource of permission ${resource}.${action} (auth.resources.${resource})`);
  if (!spanish.has(`auth.actions.${action}`))
    problems.push(`no label for the action of permission ${resource}.${action} (auth.actions.${action})`);
}

// 3: literal keys used in the code.
const namespaces = new Set(namespaceDirs().map(({ name }) => name));
function sources(dir, found = []) {
  for (const entry of readdirSync(dir)) {
    const path = join(dir, entry);
    if (statSync(path).isDirectory()) {
      if (entry !== 'node_modules' && entry !== 'api') sources(path, found);
    } else if (/\.(ts|html)$/.test(entry) && !entry.endsWith('.spec.ts')) found.push(path);
  }
  return found;
}
const literal = /['"]((?:[a-z][A-Za-z0-9]*)(?:\.[A-Za-z0-9_]+)+)['"]/g;
// A list of codes (`requireAnyPermission('a.b', 'c.d')`, `anyOf: ['a.b']`, slice 20c) is read from its opening.
const permissionContext =
  /(?:requirePermission\(|requireAnyPermission\([^)]*|anyOf:\s*\[[^\]]*|alsoRequires:\s*\[[^\]]*|permissions:\s*\[[^\]]*|\.can\(|permission:\s*|bbaCan=)$/;
// A key built at run time: `'x.y.' + value` or a template literal `x.y.${value}`. Spec files are not read.
const builtPrefix = /['"`]([a-z][A-Za-z0-9]*(?:\.[A-Za-z0-9_]+)+)\.['"`]?\s*(?:\+|\$\{)/g;
const builtInTemplate = /`([a-z][A-Za-z0-9]*(?:\.[A-Za-z0-9_]+)+)\.\$\{/g;
const builtPrefixes = new Set();
for (const file of sources(join(ROOT, 'projects'))) {
  const text = readFileSync(file, 'utf8');
  if (file.endsWith('.ts'))
    for (const match of [...text.matchAll(builtPrefix), ...text.matchAll(builtInTemplate)]) {
      const prefix = match[1];
      if (!namespaces.has(prefix.split('.')[0])) continue;
      builtPrefixes.add(prefix);
      if (!isObjectAt(prefix)) problems.push(`${relative(ROOT, file)}: key prefix ${prefix}. has no object in the catalogue`);
    }
  for (const match of text.matchAll(literal)) {
    const key = match[1];
    if (!namespaces.has(key.split('.')[0])) continue;
    // A permission code (`audit.read`) is not a translation key, even when its resource is also an area's namespace.
    if (permissionContext.test(text.slice(Math.max(0, match.index - 120), match.index))) continue;
    if (!spanish.has(key)) problems.push(`${relative(ROOT, file)}: key ${key} has no translation`);
  }
}

if (problems.length > 0) {
  console.error(problems.map((problem) => `i18n: ${problem}`).join('\n'));
  process.exit(1);
}
console.log(
  `i18n ok: ${spanish.size} keys, ${errorCodes.length} error codes, ${fieldCodes.length} field error codes, ${permissionCodes.length} permission codes, ${builtPrefixes.size} built-key prefixes`
);
