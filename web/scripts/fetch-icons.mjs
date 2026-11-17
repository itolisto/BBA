// Downloads the self-hosted subset of Material Symbols Outlined (ADR-0008) into projects/ui/fonts/.
//   node scripts/fetch-icons.mjs
// The subset is the `icon_names=` list in projects/web/src/index.html, the one list of icon names the app may use (the
// design-system audit checks every icon in the code against it). Run this after adding a name there, and commit the font.
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const INDEX = join(ROOT, 'projects/web/src/index.html');
const TARGET = join(ROOT, 'projects/ui/fonts/material-symbols-outlined.woff2');

const match = readFileSync(INDEX, 'utf8').match(/icon_names=([^&"]*)/);
if (!match) throw new Error('no icon_names= list in projects/web/src/index.html');
const names = match[1]
  .split(',')
  .map((name) => name.trim())
  .filter(Boolean);
const sorted = [...names].sort();
if (sorted.join(',') !== names.join(',')) throw new Error(`icon_names= must be sorted: ${sorted.join(',')}`);

// FILL 0..1 so the active navigation item can use FILL=1 (components.md, "Icons"); weight 400, optical size 24.
const css = `https://fonts.googleapis.com/css2?family=Material+Symbols+Outlined:opsz,wght,FILL,GRAD@24,400,0..1,0&icon_names=${names.join(',')}&display=block`;
// A current browser's User-Agent, or the service answers with an older font format.
const headers = {
  'User-Agent': 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36'
};
const stylesheet = await (await fetch(css, { headers })).text();
const url = stylesheet.match(/url\((https:[^)]+)\)\s*format\('woff2'\)/)?.[1];
if (!url) throw new Error(`no woff2 in the answer:\n${stylesheet}`);
const font = Buffer.from(await (await fetch(url, { headers })).arrayBuffer());
writeFileSync(TARGET, font);
console.log(`icons: ${names.length} names, ${font.length} bytes -> projects/ui/fonts/material-symbols-outlined.woff2`);
