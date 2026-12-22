#!/usr/bin/env python3
"""Cleans capture data before it is kept or committed: keeps measurements, labels and lead texts, drops row content.

    python3 -I scripts/ux-capture/sanitize.py FILE [FILE ...]      rewrites each .jsonl / .json file in place

What it does (and fails on, so nothing slips into a baseline):
  * drops `row.text` (the first row's text of a list page: a record's content);
  * replaces every name and code of the client's item master (db/seeds/data/astra_items.csv: the one file allowed to
    hold it, CLAUDE.md "The prototype") found in a string with <item> / <item-code>;
  * fails when the demo password (BBA_DEMO_PASSWORD, when set) or an e-mail address outside @example.test is found.
Idempotent: a clean file comes out unchanged.
"""
import csv, json, os, pathlib, re, sys

HERE = pathlib.Path(__file__).resolve().parent
ITEMS = HERE.parent.parent / 'db' / 'seeds' / 'data' / 'astra_items.csv'
EMAIL = re.compile(r'[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+')
# a capture's own file names carry "@user" suffixes (cash-desk@cajero__light-1280.png): not an address
SHOT_NAME = re.compile(r'@[a-z0-9]+(?:__|\.[A-Z]\.json|\.png)')


def load_items():
    if not ITEMS.exists():
        sys.exit(f'sanitize: {ITEMS} not found (the item master is read to strip its names)')
    names, codes = set(), set()
    with ITEMS.open(encoding='utf-8', newline='') as f:
        for r in csv.DictReader(f):
            n, c = (r.get('nombre') or '').strip(), (r.get('codigo') or '').strip()
            if len(n) >= 8: names.add(n)
            if len(c) >= 6 and c.isdigit(): codes.add(c)
    nr = re.compile('(?<![A-Za-z0-9])(' + '|'.join(re.escape(n) for n in sorted(names, key=len, reverse=True)) + ')(?![A-Za-z0-9])')
    cr = re.compile('(?<![A-Za-z0-9])(' + '|'.join(re.escape(c) for c in sorted(codes)) + ')(?![A-Za-z0-9])')
    return nr, cr


class Cleaner:
    def __init__(self):
        self.names, self.codes = load_items()
        self.pw = os.environ.get('BBA_DEMO_PASSWORD', '')
        self.stripped = {'row.text': 0, 'item names': 0, 'item codes': 0}

    def text(self, s):
        if self.pw and self.pw in s:
            sys.exit('sanitize: the demo password is in the data; nothing written')
        for m in EMAIL.findall(SHOT_NAME.sub('', s)):
            if not m.lower().endswith('@example.test'):
                sys.exit(f'sanitize: an e-mail address outside @example.test ({m[:3]}...) is in the data; nothing written')
        if s.endswith('.png'):  # a shot's path: the file on disk keeps its name (a slug holds at most a code)
            return s
        s, n = self.names.subn('<item>', s)
        self.stripped['item names'] += n
        s, n = self.codes.subn('<item-code>', s)
        self.stripped['item codes'] += n
        return s

    def walk(self, o, path=''):
        if isinstance(o, str):
            return self.text(o)
        if isinstance(o, list):
            return [self.walk(v, path) for v in o]
        if isinstance(o, dict):
            out = {}
            for k, v in o.items():
                if path.endswith('row') and k == 'text':
                    self.stripped['row.text'] += 1
                    continue
                out[k] = self.walk(v, path + '.' + k if path else k)
            return out
        return o


def main(files):
    cl = Cleaner()
    for f in map(pathlib.Path, files):
        raw = f.read_text(encoding='utf-8')
        if f.suffix == '.jsonl':
            lines = [json.dumps(cl.walk(json.loads(l)), ensure_ascii=False) for l in raw.splitlines() if l.strip()]
            out = '\n'.join(lines) + '\n'
        elif f.suffix == '.json':
            out = json.dumps(cl.walk(json.loads(raw)), indent=1, ensure_ascii=False)
        else:  # markdown and others: text only
            out = cl.text(raw)
        f.write_text(out, encoding='utf-8')
        print(f'sanitize: {f} done')
    print('sanitize: removed', cl.stripped)


if __name__ == '__main__':
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    main(sys.argv[1:])
