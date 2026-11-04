"""Check WCAG AA contrast for every pair listed in tokens.json, in every theme.

Usage: python3 -I .claude/skills/design-system/scripts/contrast-check.py [path/to/tokens.json (default: ../references/tokens.json)]
Exit code 1 when any pair is below its minimum, or when a pair names a missing token.
"""
import json
import os
import sys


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


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    path = sys.argv[1] if len(sys.argv) > 1 else os.path.join(here, "..", "references", "tokens.json")
    with open(path, encoding="utf-8") as f:
        tokens = json.load(f)

    failures = 0
    themes = tokens["themes"]
    names = [set(t.keys()) for t in themes.values()]
    if any(n != names[0] for n in names):
        print("FAIL: themes do not define the same tokens:", sorted(set.union(*names) - set.intersection(*names)))
        failures += 1

    for theme_name, theme in themes.items():
        for pair in tokens["pairs"]:
            fg_name, bg_name, minimum = pair["fg"], pair["bg"], pair["min"]
            if fg_name not in theme or bg_name not in theme:
                print(f"FAIL [{theme_name}] unknown token in pair {fg_name} / {bg_name}")
                failures += 1
                continue
            r = ratio(theme[fg_name]["value"], theme[bg_name]["value"])
            ok = r >= minimum
            if not ok:
                failures += 1
                print(f"FAIL [{theme_name}] {fg_name} {theme[fg_name]['value']} on {bg_name} {theme[bg_name]['value']}: {r:.2f} < {minimum}")
    total = len(tokens["pairs"]) * len(themes)
    print(f"{total - failures if failures <= total else 0}/{total} checks passed" if failures == 0 else f"{failures} failure(s) of {total} checks")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
