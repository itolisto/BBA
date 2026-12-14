#!/usr/bin/env python3 -I
"""The demo seed's item master (slice 12g): reads the client's catalogue embedded in the frozen prototype V231 (line 6 only, plain
JSON) and writes, deterministically, the two data files of `db/seeds/140_demo_astra_items.sql`:

- `db/seeds/data/astra_item_nodes.csv`: the code table, one row per class, family and subfamily the importable rows name, with the
  codes Claude proposes (BR-INV-014: 1 to 6 capitals or digits); a family whose name is one of `120_demo_item_catalogue.sql`'s in the
  same class keeps that seed's code and name.
- `db/seeds/data/astra_items.csv`: the importable rows in the import's own format (UC-INV-035, the page "Importar artículos" reads
  the same file), so the demo seed and an import of the file give the same catalogue.

What is read and what is never read (root CLAUDE.md, "The prototype"; BR-INV-033): per row the code, barcode, name, kind, class
code, family and subfamily names, load status, review note and unit. Never the source price (column 17), the synthetic reference
cost (column 20), the stock, the accounts or the short name. Rows whose load status is "REVISAR ANTES DE CARGAR" or "NO ACTIVAR",
and rows that are not a `PRODUCTO` (the 17 services and the 15 kindless ones), are not written; the 15 gift certificates and
vouchers (N-20) are among the kindless rows and stay out. The prototype's other lines (its associates' names and codes among them)
are never read: the file is read up to line 6 and no further.

The script prints counts only, never a row, and refuses to write when the counts differ from the T-INV list's (2,574 rows: AB 1,060,
SO 1,471, RE 43; 26 families, 124 subfamilies; 19 blank units, 247 review notes).

Usage, from the repository root: python3 -I scripts/catalogue-seed.py docs/prototype4/ASTRA_V270.html (V270's line 6 is identical to
V231's, so either file gives the same data files)
"""
import csv
import io
import json
import re
import sys
import unicodedata
from collections import Counter, OrderedDict
from pathlib import Path

BLOCKED = {'REVISAR ANTES DE CARGAR', 'NO ACTIVAR'}
# Columns of the embedded rows (counted 2026-12-08): the only ones read.
CODE, BARCODE, NAME, KIND, CLASS, FAMILY, SUBFAMILY, STATUS, NOTE, UNIT = 0, 1, 2, 4, 5, 6, 7, 11, 16, 19
EXPECTED = {'rows': 2574, 'AB': 1060, 'SO': 1471, 'RE': 43, 'families': 26, 'subfamilies': 124, 'blank units': 19, 'notes': 247}
# 120_demo_item_catalogue.sql's families (class, code, name): a family of the same name keeps its code and name.
SEEDED = [
    ('AB', 'BEB', 'Bebidas'), ('AB', 'SNK', 'Golosinas y snacks'), ('AB', 'PAN', 'Panadería'), ('AB', 'ALI', 'Alimentos y carnes'),
    ('AB', 'DES', 'Despensa'), ('AB', 'LIM', 'Limpieza y cuidado personal'), ('AB', 'OTR', 'Otros'),
    ('SO', 'GOR', 'Gorras'), ('SO', 'ROP', 'Ropa'), ('SO', 'ACC', 'Accesorios'), ('SO', 'PRO', 'Promocionales'), ('SO', 'OTR', 'Otros'),
    ('RE', 'REP', 'Repuestos'), ('RE', 'LLA', 'Llantas'), ('RE', 'OTR', 'Otros'),
]
STOPWORDS = {'DE', 'DEL', 'Y', 'E', 'LA', 'EL', 'LOS', 'LAS', 'PARA', 'CON', 'EN', 'A', 'AL', 'POR', 'SIN'}
NODE = re.compile(r'^[A-Z0-9]{1,6}$')
ITEM_HEADER = ['codigo', 'codigo_barras', 'nombre', 'unidad', 'tipo', 'estado_carga', 'nota_revision', 'clase', 'familia_codigo',
               'familia', 'subfamilia_codigo', 'subfamilia']
NODE_HEADER = ['clase', 'familia_codigo', 'familia', 'subfamilia_codigo', 'subfamilia', 'articulos', 'origen_familia']


def fold(text):
    """Capitals with no accents, for comparing names and making codes."""
    return ''.join(c for c in unicodedata.normalize('NFD', text.upper()) if unicodedata.category(c) != 'Mn')


def words(name):
    found = [w for w in re.split(r'[^A-Z0-9]+', fold(name)) if w]
    meaningful = [w for w in found if w not in STOPWORDS]
    return meaningful or found


def propose(name, taken):
    """A code for [name] not in [taken]: the first three letters of its first word; else two and the second word's first; else a
    digit in the third place; deterministic for a given order of names."""
    parts = words(name)
    first = parts[0]
    candidates = [first[:3]]
    if len(parts) > 1:
        candidates.append(first[:2] + parts[1][0])
    candidates += [first[:2] + str(digit) for digit in range(2, 10)]
    for code in candidates:
        if NODE.match(code) and code not in taken:
            return code
    raise SystemExit(f'no code left for a node of {len(parts)} words')


def text(value):
    return '' if value is None else str(value).strip()


def read_rows(path):
    with open(path, encoding='utf-8') as source:
        for number, line in enumerate(source, 1):
            if number == 6:
                break
        else:
            raise SystemExit('the file has no line 6')
    start = line.index('>') + 1
    end = line.rindex('</script>')
    return [row for row in json.loads(line[start:end]) if row]


def main():
    if len(sys.argv) != 2:
        raise SystemExit('usage: python3 -I scripts/catalogue-seed.py docs/prototype4/ASTRA_V270.html')
    root = Path(__file__).resolve().parent.parent
    rows = read_rows(sys.argv[1])
    items = [r for r in rows if text(r[STATUS]).upper() not in BLOCKED and text(r[KIND]).upper() == 'PRODUCTO']
    # Structure, in a fixed order: classes, then families by name, then subfamilies by name.
    families = OrderedDict()
    for r in sorted(items, key=lambda r: (text(r[CLASS]), fold(text(r[FAMILY])), fold(text(r[SUBFAMILY])))):
        families.setdefault((text(r[CLASS]), text(r[FAMILY])), OrderedDict()).setdefault(text(r[SUBFAMILY]), 0)
        families[(text(r[CLASS]), text(r[FAMILY]))][text(r[SUBFAMILY])] += 1
    counts = Counter(text(r[CLASS]) for r in items)
    found = {
        'rows': len(items), 'AB': counts['AB'], 'SO': counts['SO'], 'RE': counts['RE'], 'families': len(families),
        'subfamilies': sum(len(subs) for subs in families.values()),
        'blank units': sum(1 for r in items if not text(r[UNIT])),
        'notes': sum(1 for r in items if text(r[NOTE])),
    }
    for key, value in found.items():
        print(f'{key}: {value}')
    if found != EXPECTED:
        raise SystemExit(f'counts differ from the T-INV list: expected {EXPECTED}')

    seeded = {(c, fold(name)): (code, name) for c, code, name in SEEDED}
    taken_families = {c: {code for cc, code, _ in SEEDED if cc == c} for c, _ in families}
    family_code = {}
    reused = 0
    for (c, name) in families:
        if (c, fold(name)) in seeded:
            family_code[(c, name)] = seeded[(c, fold(name))]
            reused += 1
    for (c, name) in families:
        if (c, name) not in family_code:
            code = propose(name, taken_families[c])
            taken_families[c].add(code)
            family_code[(c, name)] = (code, name)
    subfamily_code = {}
    for key, subs in families.items():
        taken = set()
        for name in subs:
            code = propose(name, taken)
            taken.add(code)
            subfamily_code[(key, name)] = code
    for (c, name), (code, kept) in family_code.items():
        for value in (name, kept):
            if not (1 <= len(value) <= 100):
                raise SystemExit('a family name outside 1 to 100 characters')
    print(f'families kept from 120: {reused}; proposed: {len(families) - reused}')

    nodes = io.StringIO(newline='')
    writer = csv.writer(nodes, lineterminator='\n')
    writer.writerow(NODE_HEADER)
    for key, subs in families.items():
        code, name = family_code[key]
        origin = '120' if (key[0], fold(key[1])) in seeded else 'propuesto'
        for sub, n in subs.items():
            writer.writerow([key[0], code, name, subfamily_code[(key, sub)], sub, n, origin])
    item_file = io.StringIO(newline='')
    writer = csv.writer(item_file, lineterminator='\n')
    writer.writerow(ITEM_HEADER)
    for r in sorted(items, key=lambda r: text(r[CODE]).upper()):
        key = (text(r[CLASS]), text(r[FAMILY]))
        code, name = family_code[key]
        writer.writerow([
            text(r[CODE]).upper(), text(r[BARCODE]), text(r[NAME]), text(r[UNIT]), 'PRODUCTO', text(r[STATUS]).upper(), text(r[NOTE]),
            key[0], code, name, subfamily_code[(key, text(r[SUBFAMILY]))], text(r[SUBFAMILY]),
        ])
    data = root / 'db' / 'seeds' / 'data'
    (data / 'astra_item_nodes.csv').write_text(nodes.getvalue(), encoding='utf-8')
    (data / 'astra_items.csv').write_text(item_file.getvalue(), encoding='utf-8')
    print('written: db/seeds/data/astra_item_nodes.csv, db/seeds/data/astra_items.csv')


if __name__ == '__main__':
    main()
