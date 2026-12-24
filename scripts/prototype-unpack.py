#!/usr/bin/env python3
"""Unpack a packed prototype's (V344, V338) two company payloads so they can be read and cited.

`docs/prototype6/BBA_CORE_V344.html` is a loader: one line of over 4 MB holding two
gzip+base64 payloads (`core-astra`, `core-asoc`) and a pako-based start script.
This writes each payload as `<dest>/core-astra.html` and `<dest>/core-asoc.html`.
Records cite their lines as `ASTRA344 L<n>` and `ASOC344 L<n>` (`ASTRA338`, `ASOC338`
for V338, `docs/prototype5/BBA_CORE_V338.html`, passed as the second argument).

The payloads hold real personal data (the ASOC staff list, encrypted bank
accounts, member statements, a real trial balance): the destination must be
outside the repository (the session scratchpad), and nothing in them is ever
copied into a file of the repository.

Usage: python3 -I scripts/prototype-unpack.py <dest-dir> [<prototype.html>]
"""
import base64
import gzip
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT = os.path.join(ROOT, "docs", "prototype6", "BBA_CORE_V344.html")
PAYLOAD = re.compile(r'<script type="application/octet-stream" id="([a-z-]+)">(.*?)</script>', re.S)


def main(argv):
    if len(argv) not in (2, 3):
        print(__doc__.strip().splitlines()[-1], file=sys.stderr)
        return 2
    dest = os.path.realpath(argv[1])
    source = os.path.realpath(argv[2]) if len(argv) == 3 else DEFAULT
    root = os.path.realpath(ROOT)
    # APFS is case-insensitive by default: compare paths case-folded.
    if os.path.normcase(dest).lower().startswith(os.path.normcase(root).lower() + os.sep) or dest.lower() == root.lower():
        print(f"refused: {dest} is inside the repository; unpack into the session scratchpad", file=sys.stderr)
        return 1
    with open(source, encoding="utf-8") as f:
        html = f.read()
    found = PAYLOAD.findall(html)
    if not found:
        print(f"no payloads found in {source}", file=sys.stderr)
        return 1
    os.makedirs(dest, exist_ok=True)
    for name, data in found:
        raw = gzip.decompress(base64.b64decode(data.strip()))
        out = os.path.join(dest, f"{name}.html")
        with open(out, "wb") as f:
            f.write(raw)
        lines = raw.count(b"\n") + (0 if raw.endswith(b"\n") else 1)
        print(f"{out}: {len(raw)} bytes, {lines} lines")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
