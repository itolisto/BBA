#!/usr/bin/env python3
"""Split each backend/usecase/UseCase-<MOD>.md into one file per use case (user decision, 2026-12-12).

Each `### UC-<MOD>-NNN: title` section, up to the next `##` or `###` heading, moves verbatim to
backend/usecase/<MOD>/UC-<MOD>-NNN.md. In the module file the section is replaced by one link line:

    - [UC-PAY-016: title](PAY/UC-PAY-016.md)

so the module file keeps its path (migrations, code and docs cite it) and becomes the index. A `###` heading that is not a
use case (a group's introduction, a revision note) stays in the module file where it was. `expand()` puts every section
back in place of its link line; `scripts/contract-check.py` reads the module files through it, so it sees exactly the
text it saw before the split. The script refuses to write unless the expansion gives back every module file byte for byte.

Run once: python3 -I scripts/split-usecases.py [--check]
"""
import glob
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
USECASE_DIR = os.path.join(ROOT, "backend", "usecase")
UC_HEADING = re.compile(r"^### (UC-([A-Z]+)-\d{3}): (.*)$")
LINK = re.compile(r"^- \[(UC-[A-Z]+-\d{3}): .*\]\(([A-Z]+/UC-[A-Z]+-\d{3}\.md)\)$")


def expand(path):
    """The module file's lines with every link line replaced by its use case's lines."""
    out = []
    base = os.path.dirname(path)
    with open(path, encoding="utf-8") as f:
        for line in f.read().split("\n"):
            m = LINK.match(line)
            if m:
                with open(os.path.join(base, m.group(2)), encoding="utf-8") as uc:
                    text = uc.read()
                out.extend(text[:-1].split("\n") if text.endswith("\n") else text.split("\n"))
            else:
                out.append(line)
    return out


def split(text, module):
    lines = text.split("\n")
    index, files, i = [], {}, 0
    for line in lines:
        if LINK.match(line):
            raise SystemExit(f"UseCase-{module}.md already holds a link line: {line}")
    while i < len(lines):
        m = UC_HEADING.match(lines[i])
        if not m:
            index.append(lines[i])
            i += 1
            continue
        uc_id, uc_module, title = m.groups()
        if uc_module != module:
            raise SystemExit(f"{uc_id} sits in UseCase-{module}.md")
        if uc_id in files:
            raise SystemExit(f"{uc_id} is defined twice in UseCase-{module}.md")
        j = i + 1
        while j < len(lines) and not lines[j].startswith(("## ", "### ")):
            j += 1
        body = lines[i:j]
        # the blank lines before the next heading stay in the index, so the index reads as a list
        while len(body) > 1 and body[-1] == "":
            body.pop()
            j -= 1
        files[uc_id] = "\n".join(body) + "\n"
        index.append(f"- [{uc_id}: {title}]({module}/{uc_id}.md)")
        i = j
    return "\n".join(index), files


def main():
    check_only = "--check" in sys.argv
    paths = sorted(glob.glob(os.path.join(USECASE_DIR, "UseCase-*.md")))
    total = 0
    plans = []
    for path in paths:
        module = os.path.basename(path)[len("UseCase-"):-3]
        with open(path, encoding="utf-8") as f:
            original = f.read()
        if os.path.isdir(os.path.join(USECASE_DIR, module)):
            raise SystemExit(f"backend/usecase/{module}/ exists already: the split has run")
        index, files = split(original, module)
        expected = sum(1 for line in original.split("\n") if UC_HEADING.match(line))
        if len(files) != expected:
            raise SystemExit(f"{module}: {len(files)} files for {expected} headings")
        # prove the expansion gives back the original, in memory
        rebuilt = []
        for line in index.split("\n"):
            m = LINK.match(line)
            if m:
                text = files[m.group(1)]
                rebuilt.extend(text[:-1].split("\n"))
            else:
                rebuilt.append(line)
        if "\n".join(rebuilt) != original:
            raise SystemExit(f"{module}: the expansion does not give back the original")
        total += len(files)
        plans.append((path, module, index, files))
    print(f"{total} use cases in {len(paths)} modules; expansion verified")
    if check_only:
        return
    for path, module, index, files in plans:
        with open(path, encoding="utf-8") as f:
            original = f.read()
        os.makedirs(os.path.join(USECASE_DIR, module))
        for uc_id, text in files.items():
            with open(os.path.join(USECASE_DIR, module, f"{uc_id}.md"), "w", encoding="utf-8") as f:
                f.write(text)
        with open(path, "w", encoding="utf-8") as f:
            f.write(index)
        if "\n".join(expand(path)) != original:
            raise SystemExit(f"{module}: written, but the files on disk do not expand to the original")
    print("written; the files on disk expand to the originals")


if __name__ == "__main__":
    main()
