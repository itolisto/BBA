"""Check WCAG AA contrast for every pair listed in tokens.json, in every theme, and keep the
CSS variable inventory in foundations.md in step with tokens.json.

Usage:
  python3 -I .claude/skills/design-system/scripts/contrast-check.py [tokens.json]   contrast pairs (exit 1 on a failure)
  python3 -I .../contrast-check.py --report [tokens.json]      markdown table of every pair and ratio per theme
  python3 -I .../contrast-check.py --inventory [tokens.json]   the CSS variable names tokens.json generates, one per line
  python3 -I .../contrast-check.py --check-inventory [tokens.json]
                                                               exit 1 when the <!-- tokens:start --> block of
                                                               references/foundations.md differs from --inventory

The default tokens.json is ../references/tokens.json. The variable names follow the mapping in
css_variables() below, which is the one place that defines how a token becomes a CSS custom property
(documented in references/foundations.md, "Token inventory").
"""
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
DEFAULT_TOKENS = os.path.join(HERE, "..", "references", "tokens.json")
FOUNDATIONS = os.path.join(HERE, "..", "references", "foundations.md")


def channel(c):
    c = c / 255.0
    return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4


def luminance(hex_color):
    h = hex_color.lstrip("#")
    if len(h) != 6:
        raise ValueError(f"expected #RRGGBB, got {hex_color!r}")
    r, g, b = (int(h[i:i + 2], 16) for i in (0, 2, 4))
    return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b)


def ratio(fg, bg):
    a, b = luminance(fg), luminance(bg)
    hi, lo = max(a, b), min(a, b)
    return (hi + 0.05) / (lo + 0.05)


def load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def css_variables(tokens):
    """Every CSS custom property the tokens generate: {name: value-or-None}.

    Theme colours keep their token name (--bg-page). Scale tokens are prefixed by their family
    (--space-4, --radius-md, --shadow-md, --font-body, --font-size-body, --font-weight-semibold,
    --line-height-body, --letter-spacing-overline, --z-dropdown, --motion-fast, --motion-easing,
    --icon-md, --focus-ring-width, --focus-ring-offset, --sidenav-width, --sidenav-collapsed,
    --content-padding). Density emits --control-height / --row-height for the default of each
    (forms comfortable, tables compact) plus the other variant with a suffix. Breakpoints are not
    CSS variables (SCSS mixins and CDK BreakpointObserver use them) and are left out.
    """
    out = {}
    first_theme = next(iter(tokens["themes"].values()))
    for name in first_theme:
        out[f"--{name}"] = None
    scale = tokens["scale"]
    prefixes = {
        "font-family": "--font-", "font-size": "--font-size-", "font-weight": "--font-weight-",
        "line-height": "--line-height-", "letter-spacing": "--letter-spacing-", "space": "--space-",
        "radius": "--radius-", "shadow": "--shadow-", "z-index": "--z-", "motion": "--motion-",
        "icon-size": "--icon-", "focus": "--focus-", "layout": "--",
    }
    for family, prefix in prefixes.items():
        for key, value in scale.get(family, {}).items():
            if key == "status":
                continue
            out[f"{prefix}{key}"] = value
    density = scale.get("density", {})
    comfortable, compact = density.get("comfortable", {}), density.get("compact", {})
    out["--control-height"] = comfortable.get("control-height")
    out["--control-height-compact"] = compact.get("control-height")
    out["--row-height"] = compact.get("table-row")
    out["--row-height-comfortable"] = comfortable.get("table-row")
    return out


def inventory(tokens):
    return sorted(css_variables(tokens))


def foundations_block(text):
    m = re.search(r"<!-- tokens:start -->\s*```\s*(.*?)```\s*<!-- tokens:end -->", text, re.S)
    return [l.strip() for l in m.group(1).splitlines() if l.strip()] if m else None


def check_pairs(tokens, report=False):
    failures = 0
    themes = tokens["themes"]
    names = [set(t.keys()) for t in themes.values()]
    if any(n != names[0] for n in names):
        print("FAIL: themes do not define the same tokens:", sorted(set.union(*names) - set.intersection(*names)))
        failures += 1
    rows = []
    for pair in tokens["pairs"]:
        fg_name, bg_name, minimum = pair["fg"], pair["bg"], pair["min"]
        cells = []
        for theme_name, theme in themes.items():
            if fg_name not in theme or bg_name not in theme:
                print(f"FAIL [{theme_name}] unknown token in pair {fg_name} / {bg_name}")
                failures += 1
                cells.append("missing")
                continue
            r = ratio(theme[fg_name]["value"], theme[bg_name]["value"])
            ok = r >= minimum
            if not ok:
                failures += 1
                if not report:
                    print(f"FAIL [{theme_name}] {fg_name} {theme[fg_name]['value']} on {bg_name} {theme[bg_name]['value']}: {r:.2f} < {minimum}")
            cells.append(f"{r:.2f}{'' if ok else ' FAIL'}")
        rows.append((fg_name, bg_name, minimum, cells, pair.get("note", "")))
    total = len(tokens["pairs"]) * len(themes)
    if report:
        heads = list(themes)
        print("| Foreground | Background | Min | " + " | ".join(heads) + " | Note |")
        print("|---|---|---|" + "---|" * len(heads) + "---|")
        for fg, bg, mn, cells, note in rows:
            print(f"| `{fg}` | `{bg}` | {mn} | " + " | ".join(cells) + f" | {note} |")
        print()
    print(f"{total}/{total} checks passed" if failures == 0 else f"{failures} failure(s) of {total} checks")
    return 1 if failures else 0


def main(argv):
    mode = "check"
    args = []
    for a in argv:
        if a in ("--report", "--inventory", "--check-inventory"):
            mode = a[2:]
        else:
            args.append(a)
    tokens = load(args[0] if args else DEFAULT_TOKENS)

    if mode == "inventory":
        print("\n".join(inventory(tokens)))
        return 0
    if mode == "check-inventory":
        with open(FOUNDATIONS, encoding="utf-8") as f:
            block = foundations_block(f.read())
        if block is None:
            print("FAIL: references/foundations.md has no <!-- tokens:start --> ... <!-- tokens:end --> block")
            return 1
        want = inventory(tokens)
        if block != want:
            missing = sorted(set(want) - set(block))
            extra = sorted(set(block) - set(want))
            print("FAIL: the token inventory in foundations.md is stale."
                  f" Missing: {missing or 'none'}. Extra: {extra or 'none'}."
                  " Regenerate it with --inventory.")
            return 1
        print(f"inventory in step: {len(want)} variables")
        return 0
    return check_pairs(tokens, report=(mode == "report"))


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))


def check_pairs_rows(tokens):
    """(fg, bg, min, [ratio per theme], note) for every pair; used by export-design-system.py."""
    rows = []
    for pair in tokens["pairs"]:
        cells = []
        for theme in tokens["themes"].values():
            r = ratio(theme[pair["fg"]]["value"], theme[pair["bg"]]["value"])
            cells.append(f"{r:.2f}{'' if r >= pair['min'] else ' FAIL'}")
        rows.append((pair["fg"], pair["bg"], pair["min"], cells, pair.get("note", "")))
    return rows
