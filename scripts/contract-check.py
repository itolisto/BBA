#!/usr/bin/env python3
"""Checks that the contract documents and the code agree (root CLAUDE.md, "Contract rules"; docs/harness.md).

Usage: python3 -I scripts/contract-check.py [--verbose]

Errors (exit 1):
  rules        a BR-XXX-NNN mentioned anywhere (docs, use cases, code, migrations) that no rule file defines;
               a Confirmed rule with no enforcing use case whose "Enforced by" does not declare the gap;
               an "Enforced by" naming a use case id that its module's use case file does not have;
               a use case's **Rules:** line naming a rule whose "Enforced by" does not name that use case back.
  use cases    a use case heading with no row in its "Use Cases by Actor" table, or the reverse; an endpoint cell that is
               not `METHOD /path`; a permission that backend/PERMISSIONS.md does not list; an error code in "Error Codes
               Used" that backend/ERROR_CODES.md does not list.
  openapi      an operation in backend/openapi.json whose summary does not start with an existing use case id, or whose
               method and path differ from that use case's endpoint; an implemented use case missing from openapi.json.
  ids          a test case id defined twice (ids are stable and never reused)
  tests        an `api` test case of a use case whose backend is implemented with no backend test named by its TC id;
               an `e2e` test case of a use case whose web is implemented with no web e2e test named by it; a TC id in a
               test name that no use case has (stale or mistyped).

Warnings (listed, exit 0): Confirmed rules whose missing enforcer is declared as a gap; operations of use cases still
Designed (the endpoint stub lands first, ADR-0013); an item of a module's "Not written yet" list, or a `deferred: UC-XXX`
row of a parity table, that waits for a prefix which already has an implemented use case (the deferral may be stale).

Implementation status comes from each use case file's "Implementation Status" table: "Backend implemented ..." means the
backend is built; "Implemented (backend and web) ..." means both; anything else is designed only.
Plain Python, no dependencies; run with -I.
"""
import glob
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RULES_DIR = os.path.join(ROOT, "backend", "rules")
USECASE_DIR = os.path.join(ROOT, "backend", "usecase")
OPENAPI = os.path.join(ROOT, "backend", "openapi.json")
PERMISSIONS = os.path.join(ROOT, "backend", "PERMISSIONS.md")
ERROR_CODES = os.path.join(ROOT, "backend", "ERROR_CODES.md")
BACKEND_TESTS = os.path.join(ROOT, "backend")
WEB_E2E = os.path.join(ROOT, "web", "e2e")

# Folders never scanned for references: build output, dependencies, generated code, the frozen prototype.
PRUNE = {".git", "node_modules", "build", "dist", ".gradle", ".gradle-user-home", ".angular", ".kotlin", "test-results",
         "playwright-report", "prototype", "artifact"}
SCANNED = (".md", ".kt", ".kts", ".sql", ".ts", ".html", ".py", ".sh", ".mjs", ".json", ".yml")

BR_ID = re.compile(r"\bBR-[A-Z]+-\d{3}\b")
UC_ID = re.compile(r"\bUC-[A-Z]+-\d{3}\b")
TC_ID = re.compile(r"\bTC-[A-Z]+-\d{3}-\d{2}\b")
ENDPOINT = re.compile(r"^`(GET|POST|PUT|PATCH|DELETE) (/[^`\s]*)`$")
PERMISSION = re.compile(r"`?([a-z_]+\.[a-z_]+)`?")

errors, warnings = [], []


def rel(path):
    return os.path.relpath(path, ROOT)


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


USECASE_LINK = re.compile(r"^- \[(UC-[A-Z]+-\d{3}): .*\]\(([A-Z]+/UC-[A-Z]+-\d{3}\.md)\)$")


def usecase_lines(path):
    """A module file's lines, each link line `- [UC-…: title](MOD/UC-….md)` replaced by that use case's own file
    (one file per use case since 2026-12-12, scripts/split-usecases.py), so the checks read the module as one text."""
    out = []
    for line in read(path).split("\n"):
        link = USECASE_LINK.match(line)
        if link:
            text = read(os.path.join(os.path.dirname(path), link.group(2)))
            out.extend((text[:-1] if text.endswith("\n") else text).split("\n"))
        else:
            out.append(line)
    return out


def cells(line):
    return [c.strip() for c in line.strip().strip("|").split("|")]


# --- rules -------------------------------------------------------------------------------------------------------
def parse_rules():
    rules = {}
    for path in sorted(glob.glob(os.path.join(RULES_DIR, "BR-*.md"))):
        text = read(path)
        for m in re.finditer(r"^### (BR-[A-Z]+-\d{3}):.*?(?=^### |\Z)", text, re.S | re.M):
            body = m.group(0)
            field = lambda name: (re.search(rf"^\| {name} \| (.*?) \|\s*$", body, re.M) or [None, ""])[1]
            if m.group(1) in rules:
                errors.append(f"rules: {m.group(1)} is defined twice")
            rules[m.group(1)] = {"status": field("Status"), "enforced": field("Enforced by"), "file": rel(path)}
    return rules


def source_files():
    for dirpath, dirnames, filenames in os.walk(ROOT):
        dirnames[:] = [d for d in dirnames if d not in PRUNE and not (d == "api" and dirpath.endswith(os.path.join("web", "projects")))
                       and not (d == "worktrees" and dirpath == os.path.join(ROOT, ".claude"))  # other sessions' checkouts
                       and not (d == "sources" and dirpath == os.path.join(ROOT, "docs", "decisions"))  # frozen history: ids as they were then
                       and not (d == "lists" and dirpath == os.path.join(ROOT, "docs", "decisions"))]  # proposals: they name ids before the build defines them
        for name in filenames:
            if name.endswith(SCANNED):
                yield os.path.join(dirpath, name)


# --- use cases ---------------------------------------------------------------------------------------------------
def parse_usecases():
    """{module: {"file", "ucs": {id: {...}}, "rows": {id: {...}}}}"""
    modules = {}
    for path in sorted(glob.glob(os.path.join(USECASE_DIR, "UseCase-*.md"))):
        module = os.path.basename(path)[len("UseCase-"):-3]
        lines = usecase_lines(path)
        ucs, rows, status = {}, {}, {}
        section, current, layer_col = None, None, None
        for line in lines:
            if line.startswith("## "):
                section, current = line[3:].strip(), None
                continue
            heading = re.match(r"^### (UC-[A-Z]+-\d{3}): (.*)$", line)
            if heading:
                current = heading.group(1)
                ucs[current] = {"title": heading.group(2), "rules": set(), "tcs": {}}
                continue
            if current and line.startswith("**Rules:**"):
                ucs[current]["rules"] = set(BR_ID.findall(line))
            if not line.startswith("|"):
                continue
            row = cells(line)
            if section == "Use Cases by Actor" and UC_ID.fullmatch(row[0]) and len(row) >= 5:
                rows[row[0]] = {"title": row[1], "endpoint": row[2], "permission": row[3], "rules": set(BR_ID.findall(row[4]))}
            elif section == "Implementation Status" and UC_ID.fullmatch(row[0]):
                status[row[0]] = row[1]
            elif section == "Error Codes Used" and re.fullmatch(r"`[A-Z][A-Z0-9_]+`", row[0]):
                modules.setdefault("_codes", []).append((module, row[0].strip("`")))
            elif current and row[0] in ("TC ID",):
                layer_col = len(row) - 1 if row[-1].lower() == "layer" else None
            elif current and TC_ID.fullmatch(row[0]):
                layer = row[layer_col].lower() if layer_col is not None and layer_col < len(row) else ""
                if row[0] in ucs[current]["tcs"] or any(row[0] in other["tcs"] for other in ucs.values()):
                    errors.append(f"use cases: test case {row[0]} is defined twice in {rel(path)}")
                ucs[current]["tcs"][row[0]] = layer
        for uc_id, text in status.items():
            if uc_id in ucs:
                lowered = text.lower()
                ucs[uc_id]["backend"] = "implemented" in lowered
                ucs[uc_id]["web"] = "web" in lowered and "implemented" in lowered and "web pending" not in lowered
        modules[module] = {"file": rel(path), "ucs": ucs, "rows": rows}
    return modules


def registry_codes():
    text = read(ERROR_CODES)
    return set(re.findall(r"^\| `([A-Z][A-Z0-9_]+)` \|", text, re.M))


def registry_permissions():
    text = read(PERMISSIONS)
    return set(re.findall(r"^\| `([a-z_]+\.[a-z_]+)` \| [^`]", text, re.M))


def test_ids(root, suffixes):
    found = {}
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in PRUNE]
        for name in filenames:
            if name.endswith(suffixes) and ("test" in dirpath.split(os.sep) or root == WEB_E2E):
                path = os.path.join(dirpath, name)
                for tc in TC_ID.findall(read(path)):
                    found.setdefault(tc, rel(path))
    return found


def main(argv):
    verbose = "--verbose" in argv
    rules = parse_rules()
    modules = parse_usecases()
    codes_cited = modules.pop("_codes", [])
    all_ucs = {uc: (module, data) for module, m in modules.items() for uc, data in m["ucs"].items()}

    # rules: dangling references
    for path in source_files():
        for ref in sorted(set(BR_ID.findall(read(path)))):
            if ref not in rules:
                errors.append(f"rules: {rel(path)} mentions {ref}, which no rule file defines")

    for rule_id, rule in sorted(rules.items()):
        enforcers = set(UC_ID.findall(rule["enforced"]))
        if rule["status"].startswith("Confirmed") and not enforcers:
            target = warnings if "gap" in rule["enforced"].lower() else errors
            target.append(f"rules: {rule_id} is Confirmed and no use case enforces it ({rule['enforced'] or 'empty'})")
        for uc in sorted(enforcers):
            module = uc.split("-")[1]
            if module in modules and uc not in modules[module]["ucs"]:
                errors.append(f"rules: {rule_id} is enforced by {uc}, which {modules[module]['file']} does not have")

    # deferrals to a prefix that is already built
    built = {uc.split("-")[1] for uc, (_, data) in all_ucs.items() if data.get("backend")}
    for path in sorted(glob.glob(os.path.join(USECASE_DIR, "UseCase-*.md"))):
        own = os.path.basename(path)[len("UseCase-"):-3]
        in_list = False
        for number, line in enumerate(usecase_lines(path), 1):
            if line.startswith("#"):
                in_list = False
            if "Not written yet" in line:
                in_list = True
                continue
            parity = line.startswith("|") and "deferred:" in line
            if not ((in_list and line.startswith("- ")) or parity):
                if in_list and line.strip() and not line.startswith(("- ", "  ")):
                    in_list = False
                continue
            text = line.split("deferred:", 1)[1] if parity else line
            for prefix in sorted(set(re.findall(r"\bUC-([A-Z]+)\b(?!-\d)", text))):
                if prefix in built and prefix != own:
                    warnings.append(f"deferrals: {rel(path)}:{number} waits for UC-{prefix}, which is implemented: is it still waiting?")

    # use cases
    permissions = registry_permissions()
    codes = registry_codes()
    for module, m in sorted(modules.items()):
        for uc in sorted(set(m["ucs"]) - set(m["rows"])):
            errors.append(f"use cases: {uc} has no row in the 'Use Cases by Actor' table of {m['file']}")
        for uc in sorted(set(m["rows"]) - set(m["ucs"])):
            errors.append(f"use cases: {uc} is in the 'Use Cases by Actor' table of {m['file']} but has no section")
        for uc, row in sorted(m["rows"].items()):
            if not ENDPOINT.match(row["endpoint"]):
                errors.append(f"use cases: {uc} endpoint {row['endpoint']!r} is not `METHOD /path` (no use case without an endpoint)")
            for code in PERMISSION.findall(row["permission"]):
                if code not in permissions:
                    errors.append(f"use cases: {uc} needs permission {code}, which backend/PERMISSIONS.md does not list")
        for uc, data in sorted(m["ucs"].items()):
            for rule_id in sorted(data["rules"]):
                if rule_id in rules and uc not in rules[rule_id]["enforced"]:
                    errors.append(f"rules: {uc} cites {rule_id}, whose 'Enforced by' ({rules[rule_id]['file']}) does not name {uc}")
    for module, code in codes_cited:
        if code not in codes:
            errors.append(f"use cases: UseCase-{module}.md uses error code {code}, which backend/ERROR_CODES.md does not list")

    # openapi
    spec = json.loads(read(OPENAPI))
    in_spec = set()
    for path, item in sorted(spec.get("paths", {}).items()):
        for method, op in sorted(item.items()):
            if method not in ("get", "post", "put", "patch", "delete"):
                continue
            label = f"{method.upper()} {path}"
            m = re.match(r"^(UC-[A-Z]+-\d{3}):", op.get("summary", ""))
            if not m:
                errors.append(f"openapi: {label} has no use case id at the start of its summary")
                continue
            uc = m.group(1)
            if uc not in all_ucs:
                errors.append(f"openapi: {label} names {uc}, which no use case file has")
                continue
            in_spec.add(uc)
            module, data = all_ucs[uc]
            row = modules[module]["rows"].get(uc)
            if row and row["endpoint"] != f"`{label}`":
                errors.append(f"openapi: {uc} is {row['endpoint']} in its use case but {label} in openapi.json")
            if not data.get("backend"):
                warnings.append(f"openapi: {label} belongs to {uc}, which is still Designed (stub before behavior)")
    for uc, (module, data) in sorted(all_ucs.items()):
        if data.get("backend") and uc not in in_spec:
            errors.append(f"openapi: {uc} is implemented but backend/openapi.json has no operation for it")

    # tests
    backend_tests = test_ids(BACKEND_TESTS, (".kt",))
    web_tests = test_ids(WEB_E2E, (".spec.ts",))
    known_tcs = {tc for _, (_, data) in all_ucs.items() for tc in data["tcs"]}
    counted = {"api": 0, "e2e": 0}
    for uc, (module, data) in sorted(all_ucs.items()):
        for tc, layer in sorted(data["tcs"].items()):
            if layer == "api" and data.get("backend"):
                counted["api"] += 1
                if tc not in backend_tests:
                    errors.append(f"tests: {tc} ({uc}, api) has no backend test named by it")
            if layer == "e2e" and data.get("web"):
                counted["e2e"] += 1
                if tc not in web_tests:
                    errors.append(f"tests: {tc} ({uc}, e2e) has no web e2e test named by it")
    for tc, where in sorted({**backend_tests, **web_tests}.items()):
        if tc not in known_tcs:
            errors.append(f"tests: {where} names {tc}, which no use case has")

    for line in warnings if verbose or errors else []:
        print(f"warning: {line}")
    for line in errors:
        print(f"error: {line}", file=sys.stderr)
    summary = (f"{len(rules)} rules, {len(all_ucs)} use cases, {len(in_spec)} operations, "
               f"{counted['api']} api and {counted['e2e']} e2e test cases traced")
    if errors:
        print(f"contract-check: {len(errors)} error(s), {len(warnings)} warning(s); {summary}", file=sys.stderr)
        return 1
    print(f"contract ok: {summary}; {len(warnings)} warning(s){'' if verbose else ' (--verbose lists them)'}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
