#!/usr/bin/env node
/*
 * Every write is locked until it fails or its result shows (decision GEN-10; states.md). Run by scripts/verify.sh.
 *
 *   write   a call of a generated write operation sits in ActionLock.run, in a confirmation's `action`, or in a method that
 *           returns when its own signal says it is running (`if (this.saving()) return`) and sets that signal before the call
 *   refresh a confirmation with an `action` says how the page behind it gets fresh data (`refresh`), so the old button is never live
 *   opener  a method that opens a dialog and then reads the page again does both inside a lock, so the old buttons are never live
 *   key     an idempotency key is never renewed after a failure or because the body changed
 *
 * An exception is a comment on the line or the one above: `write-lock-ignore: <reason>`. Plain text matching on purpose, like
 * check-boundaries.sh: it finds a missing lock, it does not prove a present one.
 */
import { readFileSync, readdirSync } from 'node:fs';
import { join, relative } from 'node:path';
import ts from 'typescript';

const root = process.argv[2] ?? join(import.meta.dirname, '..');
const api = JSON.parse(readFileSync(join(root, '../backend/openapi.json'), 'utf8'));
const writes = new Set();
for (const item of Object.values(api.paths))
  for (const [method, operation] of Object.entries(item))
    if (['post', 'put', 'patch', 'delete'].includes(method)) writes.add(operation.operationId);

const files = readdirSync(join(root, 'projects'), { recursive: true })
  .map((name) => join(root, 'projects', name))
  .filter((name) => /\.ts$/.test(name) && !/\.spec\.ts$|\/api\/|node_modules/.test(name));

const found = { write: [], refresh: [], opener: [], key: [] };
let calls = 0;
for (const file of files) {
  const text = readFileSync(file, 'utf8');
  const source = ts.createSourceFile(file, text, ts.ScriptTarget.Latest, true);
  const lines = text.split('\n');
  const report = (kind, node, what) => {
    const line = source.getLineAndCharacterOfPosition(node.getStart()).line;
    // The comment may sit above a wrapped statement, so the statement's first line counts too.
    let statement = node;
    while (statement.parent && !ts.isStatement(statement) && !ts.isPropertyAssignment(statement) && !ts.isClassElement(statement))
      statement = statement.parent;
    const first = source.getLineAndCharacterOfPosition(statement.getStart()).line;
    const near = [lines[line], lines[line - 1], lines[first], lines[first - 1]].join('\n');
    if (!/write-lock-ignore: \S/.test(near)) found[kind].push(`${relative(root, file)}:${line + 1} ${what}`);
  };
  const visit = (node) => {
    if (ts.isCallExpression(node) && ts.isPropertyAccessExpression(node.expression)) {
      const name = node.expression.name.text;
      const target = node.expression.expression;
      if (writes.has(name) && target.kind !== ts.SyntaxKind.ThisKeyword) {
        calls++;
        if (!locked(node)) report('write', node, name);
      }
      if (
        name === 'open' &&
        /dialog/i.test(target.getText()) &&
        node.arguments[0] &&
        ts.isIdentifier(node.arguments[0]) &&
        readsAfter(node)
      )
        report('opener', node, node.arguments[0].text);
      if (name === 'renew' && /key/i.test(target.getText()) && renewedByHand(node)) report('key', node, node.getText());
      if (name === 'confirm' && node.arguments[0] && ts.isObjectLiteralExpression(node.arguments[0])) {
        const names = node.arguments[0].properties.map((property) => property.name?.getText());
        if (names.includes('action') && !names.includes('refresh')) report('refresh', node, 'confirm without refresh');
      }
    }
    ts.forEachChild(node, visit);
  };
  visit(source);
}

function locked(call) {
  for (let node = call; node.parent; node = node.parent) {
    const parent = node.parent;
    if (ts.isPropertyAssignment(parent) && ['action', 'run'].includes(parent.name.getText())) return true;
    if (ts.isCallExpression(parent) && parent.arguments.includes(node) && /lock\w*\.run$/i.test(parent.expression.getText())) return true;
    if (ts.isClassElement(parent) || ts.isFunctionDeclaration(parent)) {
      const before = parent.getSourceFile().text.slice(parent.getStart(), call.getStart());
      return [...before.matchAll(/if \(([^\n]*)\) *(?:\{ *)?return/g)].some(([, test]) =>
        [...test.matchAll(/(?<!!)this\.(\w+)\(\)/g)].some(([, signal]) =>
          new RegExp(`this\\.${signal}\\.set\\((?!false|null)`).test(before)
        )
      );
    }
  }
  return false;
}

/** The page is read again after the dialog, and neither happens inside a lock. */
function readsAfter(call) {
  for (let node = call; node.parent; node = node.parent) {
    const parent = node.parent;
    if (ts.isCallExpression(parent) && /(lock\w*\.run|runFromTrigger)$/i.test(parent.expression.getText())) return false;
    if (ts.isClassElement(parent)) {
      const text = parent.getText();
      return (
        /this\.(?:re)?(?:load|read|fetch|refresh)\w*\(/.test(text.slice(call.getStart() - parent.getStart())) &&
        !/lock\w*\.run\(/i.test(text)
      );
    }
  }
  return false;
}

function renewedByHand(call) {
  for (let node = call; node.parent; node = node.parent) {
    if (ts.isCatchClause(node.parent)) return true;
    if (
      ts.isIfStatement(node.parent) &&
      node.parent.thenStatement === node &&
      /sentBody|IDEMPOTENCY|status/.test(node.parent.expression.getText())
    )
      return true;
    if (ts.isClassElement(node.parent)) return false;
  }
  return false;
}

let failed = false;
const say = {
  write: 'a write with no lock: use ActionLock.run (@bba/core) or a confirmation',
  refresh: 'a confirmation whose page stays stale: pass `refresh`',
  opener: 'a dialog whose page is read again with its buttons live: open it and reload inside ActionLock.run',
  key: 'a request key renewed after a failure or an edit: keep it'
};
for (const [kind, list] of Object.entries(found)) {
  if (list.length === 0) continue;
  failed = true;
  console.error(`write-lock: ${say[kind]} (${list.length})\n  ${list.join('\n  ')}`);
}
console.log(
  `write-lock: ${calls} write calls, ${found.write.length} unlocked, ${found.refresh.length} stale confirmations, ${found.opener.length} unlocked openers, ${found.key.length} wrongly renewed keys`
);
process.exit(failed ? 1 : 0);
