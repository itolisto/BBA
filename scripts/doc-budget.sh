#!/usr/bin/env bash
# The CLAUDE.md files are loaded into a session's context (the root one always, an area's one when its files are touched),
# so each has a size budget (docs/harness.md). They hold rules and routing, never history: what a slice built goes to its
# use cases' "Implementation Status" and docs/status.md (root CLAUDE.md). Fails when a file is over its budget.
set -u
cd "$(dirname "$0")/.."
fail=0
check() { # <file> <max bytes>
  local size
  size=$(wc -c < "$1" | tr -d ' ')
  if (( size > $2 )); then
    echo "doc-budget: $1 is $size bytes, over its budget of $2: move history to docs/status.md, catalogues to their on-demand file"
    fail=1
  fi
}
check CLAUDE.md 12500
check web/CLAUDE.md 20000
check backend/CLAUDE.md 28000
check db/CLAUDE.md 30000
for skill in .claude/skills/*/SKILL.md; do check "$skill" 15000; done
exit $fail
