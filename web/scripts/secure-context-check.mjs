#!/usr/bin/env node
/*
 * The AWS demo is served over plain HTTP on an IP, which is not a browser "secure context": there `crypto.randomUUID`,
 * `crypto.subtle`, `navigator.clipboard` and the other secure-context-only APIs are undefined, and a page that calls one at
 * construction goes blank. Locally everything runs on localhost (a secure context), so no test catches it. Run by scripts/verify.sh.
 *
 * Production code (`projects/**` but `*.spec.ts`) uses those APIs only inside the wrappers below, which fall back when the API is
 * missing; everything else calls the wrapper (`randomUuid` in @bba/core, `sha256Hex` in @bba/ui). `crypto.getRandomValues` works
 * on HTTP and is not listed.
 *
 * An exception is the pair in `ALLOWED` (file, API) below, or a comment on the line or the one above: `secure-context-ignore: <reason>`
 * (the use is feature-guarded or its failure is handled). Plain text matching on the syntax tree, like write-lock-check.mjs.
 */
import { readFileSync, readdirSync } from 'node:fs';
import { join, relative } from 'node:path';
import ts from 'typescript';

const root = process.argv[2] ?? join(import.meta.dirname, '..');

/** The members of `crypto` and `navigator` that exist only in a secure context. */
const SECURE_ONLY = {
  crypto: ['randomUUID', 'subtle'],
  navigator: [
    'clipboard',
    'locks',
    'serviceWorker',
    'share',
    'canShare',
    'credentials',
    'geolocation',
    'mediaDevices',
    'storage',
    'bluetooth',
    'usb',
    'hid',
    'serial',
    'wakeLock',
    'xr'
  ]
};
/** Globals that exist only in a secure context: `window.showSaveFilePicker(...)`, `new ClipboardItem(...)`. */
const SECURE_GLOBALS = ['showSaveFilePicker', 'showOpenFilePicker', 'showDirectoryPicker', 'ClipboardItem'];

/** The wrappers, and the one feature-guarded use. Paths are relative to web/. */
const ALLOWED = {
  'projects/core/src/lib/http/random-uuid.ts': ['crypto.randomUUID'],
  'projects/ui/src/lib/sha256.ts': ['crypto.subtle'],
  'projects/core/src/lib/session/session-renewal.ts': ['navigator.locks'] // behind `typeof navigator !== 'undefined' && navigator.locks`
};

const files = readdirSync(join(root, 'projects'), { recursive: true })
  .map((name) => join(root, 'projects', name))
  .filter((name) => /\.ts$/.test(name) && !/\.spec\.ts$|node_modules/.test(name));

const found = [];
for (const file of files) {
  const text = readFileSync(file, 'utf8');
  const source = ts.createSourceFile(file, text, ts.ScriptTarget.Latest, true);
  const lines = text.split('\n');
  const path = relative(root, file);
  const allowed = ALLOWED[path] ?? [];
  const report = (node, what) => {
    const line = source.getLineAndCharacterOfPosition(node.getStart()).line;
    const near = `${lines[line]}\n${lines[line - 1] ?? ''}`;
    if (!allowed.includes(what) && !/secure-context-ignore: \S/.test(near)) found.push(`${path}:${line + 1} ${what}`);
  };
  const visit = (node) => {
    if (ts.isPropertyAccessExpression(node)) {
      const receiver = node.expression.getText().replace(/^(?:window|globalThis|self)\./, '');
      if (SECURE_ONLY[receiver]?.includes(node.name.text)) report(node, `${receiver}.${node.name.text}`);
      else if (/^(?:window|globalThis|self)$/.test(node.expression.getText()) && SECURE_GLOBALS.includes(node.name.text))
        report(node, node.name.text);
    } else if (ts.isIdentifier(node) && SECURE_GLOBALS.includes(node.text) && !ts.isPropertyAccessExpression(node.parent)) {
      report(node, node.text);
    }
    ts.forEachChild(node, visit);
  };
  visit(source);
}

if (found.length > 0) {
  console.error(
    `secure-context: an API that is undefined on plain HTTP (the AWS demo), outside its wrapper: use randomUuid (@bba/core) or sha256Hex (@bba/ui), or guard it and comment \`secure-context-ignore: <reason>\` (${found.length})\n  ${found.join('\n  ')}`
  );
  process.exit(1);
}
console.log(`secure-context: ${files.length} files, no secure-context-only API outside its wrapper`);
