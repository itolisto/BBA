#!/usr/bin/env python3
"""Fail when the docs point at things that are not there, or contradict the record.

Run from the repository root: python3 -I scripts/doc-links.py

Checks every tracked Markdown file, except the frozen prototypes and decision sources:

1. A backticked repo path (`docs/...`, `backend/...`, `web/...`, `db/...`, `scripts/...`, `infra/...`, `e2e/...`,
   `.claude/...`) or a relative Markdown link that does not exist. A path may be written from the repo root, from
   the file's own folder, or from inside `web/`, `backend/` or `db/` (their CLAUDE.md files write paths that way).
2. A reference to `~/.claude/plans`: decisions live in `docs/decisions/` (its README), not in plan files.
3. An ADR called Proposed (or "propuesta") whose own Status line says Accepted.

Paths with placeholders (`<`, `*`, `...`, `NNN`) are skipped. Deliberate exceptions are in ALLOW, each with its reason.
"""
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# A build list (docs/decisions/lists/) names the files its slices will write: it is a plan, not a map.
SKIP_PREFIXES = ("docs/prototype", "docs/decisions/sources/", "docs/decisions/lists/", "db/migrations/")

ALLOW = {
    # The V231 and V136 look measurements (render shots, computed styles) stay outside the repo: they are
    # measurements, not decisions (docs/decisions/README.md, "Left outside").
    ("plans", ".claude/skills/design-system/references/tokens.json"),
    ("plans", "docs/adr/0020-v136-visual-parity.md"),
    ("plans", "docs/adr/0024-v231-look-and-shell.md"),
    # The archive's README says where each source came from.
    ("plans", "docs/decisions/README.md"),
    # Files of other projects, cited by the ADRs that compared them.
    ("path", "docs/adr/0006-token-handling.md", "docs/overview/seguridad.md"),
    ("path", "docs/adr/0007-migration-tool.md", "scripts/migrate.py"),
    # The shell's own home page, removed in slice 11a-2; the use case tells that history.
    ("path", "backend/usecase/UseCase-REP.md", "web/src/app/home/home-page.ts"),
    # A list of the design-system skill's files, written from the skill's folder.
    ("path", "docs/reviews/2026-12-08-prototype-v231.md", "scripts/export-design-system.py"),
    # ADR-0030 is Proposed: T-ASOC slice S1 writes these two files and removes both entries.
    ("path", "docs/adr/0030-asoc-member-services.md", "scripts/asoc-chart-seed.py"),
    ("path", "docs/adr/0030-asoc-member-services.md", "db/seeds/data/asoc_chart.csv"),
}
OTHER_SKILLS = ("scripts/validate_palette.js",)  # the dataviz skill's script, not this repo's

PATH = re.compile(r"`((?:\.claude|docs|scripts|backend|web|db|infra|e2e)/[A-Za-z0-9_./\-]+)`")
LINK = re.compile(r"\]\((?!https?:|mailto:|#)([^)\s#]+)(?:#[^)]*)?\)")
PLANS = re.compile(r"~/\.claude/plans")
ADR_PROPOSED = re.compile(r"ADR-(\d{4})(?![\d])(?!\s*(?:,\s*)?(?:amendment|am\.|enmienda))[^.;\n]{0,30}?\b(Proposed|propuesta)\b")


def tracked():
    out = subprocess.run(["git", "ls-files", "*.md", "*.json"], cwd=ROOT, capture_output=True, text=True, check=True)
    for path in out.stdout.split():
        if not path.startswith(SKIP_PREFIXES):
            yield path


def adr_status():
    status = {}
    adr_dir = os.path.join(ROOT, "docs", "adr")
    for name in os.listdir(adr_dir):
        m = re.match(r"(\d{4})-", name)
        if not m:
            continue
        with open(os.path.join(adr_dir, name), encoding="utf-8") as f:
            for line in f:
                s = re.match(r"\s*-?\s*\*\*Status:?\*\*:?\s*\**\s*([A-Za-z]+)", line)  # "- **Status:** Accepted ..."
                if s:
                    status[m.group(1)] = s.group(1)
                    break
    return status


def exists(path, here, rel):
    path = path.rstrip(".,:;")
    if any(t in path for t in ("<", "*", "...", "…", "NNN", "{")) or path in OTHER_SKILLS:
        return True
    if ("path", rel, path) in ALLOW:
        return True
    skill = re.match(r"(\.claude/skills/[^/]+)/", rel)  # a skill writes its own scripts/ and references/ from its folder
    for base in (ROOT, os.path.join(ROOT, here), os.path.join(ROOT, skill.group(1)) if skill else ROOT, os.path.join(ROOT, "web"), os.path.join(ROOT, "backend"),
                 os.path.join(ROOT, "db")):
        if os.path.exists(os.path.normpath(os.path.join(base, path))):
            return True
    return False


def main():
    errors = []
    status = adr_status()
    for rel in tracked():
        here = os.path.dirname(rel)
        with open(os.path.join(ROOT, rel), encoding="utf-8") as f:
            lines = f.readlines()
        for n, line in enumerate(lines, 1):
            if PLANS.search(line) and ("plans", rel) not in ALLOW:
                errors.append(f"{rel}:{n}: points at ~/.claude/plans; cite docs/decisions/ instead")
            if not rel.endswith(".md"):
                continue
            for m in PATH.finditer(line):
                if not exists(m.group(1), here, rel):
                    errors.append(f"{rel}:{n}: `{m.group(1)}` does not exist")
            for m in LINK.finditer(line):
                if not exists(m.group(1), here, rel):
                    errors.append(f"{rel}:{n}: link {m.group(1)} does not exist")
            if rel.startswith(("docs/adr/", "docs/reviews/")) or rel == "docs/status.md":
                continue  # the ADRs, the reviews and the history record the states of their day
            for m in ADR_PROPOSED.finditer(line):
                if status.get(m.group(1)) == "Accepted":
                    errors.append(f"{rel}:{n}: ADR-{m.group(1)} called {m.group(2)}, but its Status is Accepted")
    for e in errors:
        print(e)
    if errors:
        print(f"doc-links: {len(errors)} problem(s)")
        return 1
    print("doc-links: ok")
    return 0


if __name__ == "__main__":
    sys.exit(main())
