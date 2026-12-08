#!/usr/bin/env python3
"""The release number of the web, the backend and the database (ADR-0025).

    python3 -I scripts/version.py              print the three numbers
    python3 -I scripts/version.py check        exit 1 unless the three are the same (until production, ADR-0025)
    python3 -I scripts/version.py patch        raise all three by one patch (0.200.4 -> 0.200.5): the bump after each merge into main
    python3 -I scripts/version.py set X.Y.Z    set all three to X.Y.Z (for example 0.231.0 at parity with prototype V231)

Where each number lives:
- web: `web/package.json` "version", repeated by `web/package-lock.json` at its root and in `packages[""]`
  (the app shows it as "Versión" on sign-in and "Mi cuenta");
- backend: `backend/build.gradle.kts` `version = "..."`;
- database: `db/VERSION`.
Only those lines change; the files are edited as text so their formatting stays as it is.
"""

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PACKAGE = ROOT / "web" / "package.json"
LOCK = ROOT / "web" / "package-lock.json"
GRADLE = ROOT / "backend" / "build.gradle.kts"
DB = ROOT / "db" / "VERSION"

SEMVER = re.compile(r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)$")
GRADLE_LINE = re.compile(r'^(\s*version\s*=\s*")([^"]+)(")', re.MULTILINE)


def read() -> dict[str, str]:
    lock = json.loads(LOCK.read_text())
    gradle = GRADLE_LINE.search(GRADLE.read_text())
    return {
        "web": json.loads(PACKAGE.read_text())["version"],
        "web (package-lock)": lock["version"],
        'web (package-lock packages[""])': lock["packages"][""]["version"],
        "backend": gradle.group(2) if gradle else "(missing)",
        "database": DB.read_text().strip() if DB.exists() else "(missing)",
    }


def replace_json_version(path: Path, old: str, new: str, count: int) -> None:
    text = path.read_text()
    needle = f'"version": "{old}"'
    if text.count(needle) < count:
        sys.exit(f"{path.relative_to(ROOT)}: expected {count} '{needle}'")
    path.write_text(text.replace(needle, f'"version": "{new}"', count))


def write(new: str) -> None:
    if not SEMVER.match(new):
        sys.exit(f"not a version: {new} (expected MAJOR.MINOR.PATCH)")
    current = read()
    old = current["web"]
    if len(set(current.values())) != 1:
        sys.exit("the numbers differ; fix them by hand first:\n" + show(current))
    replace_json_version(PACKAGE, old, new, 1)
    # The lock file's first two "version" keys are its root and packages[""]; checked below.
    replace_json_version(LOCK, old, new, 2)
    lock = json.loads(LOCK.read_text())
    if lock["version"] != new or lock["packages"][""]["version"] != new:
        sys.exit("web/package-lock.json: the root versions were not the first two; fix it by hand")
    GRADLE.write_text(GRADLE_LINE.sub(lambda m: m.group(1) + new + m.group(3), GRADLE.read_text(), count=1))
    DB.write_text(new + "\n")
    print(f"{old} -> {new}")


def show(numbers: dict[str, str]) -> str:
    return "\n".join(f"  {name}: {value}" for name, value in numbers.items())


def main(args: list[str]) -> int:
    if not args:
        print(show(read()))
        return 0
    if args[0] == "check":
        numbers = read()
        if len(set(numbers.values())) != 1:
            print("web, backend and database must carry the same version until production (ADR-0025):", file=sys.stderr)
            print(show(numbers), file=sys.stderr)
            return 1
        print(f"version {numbers['web']} (web, backend, database)")
        return 0
    if args[0] == "patch":
        major, minor, patch = (int(n) for n in read()["web"].split("."))
        write(f"{major}.{minor}.{patch + 1}")
        return 0
    if args[0] == "set" and len(args) == 2:
        write(args[1])
        return 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
