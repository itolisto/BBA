#!/usr/bin/env python3 -I
"""The solidarity association's own chart of accounts (V338:Q8, V338:Q14, ADR-0030): reads the trial balance embedded in the unpacked
V338 payload `core-asoc` and writes, deterministically, `db/seeds/data/asoc_chart.csv`, which `db/seeds/045_demo_asoc_chart.sql`
loads into the demo tenant `...0003`.

What is read and what is never read (root CLAUDE.md, "The prototype"; ADR-0030): per account only the code, name, kind, grouping flag,
bank flag, `use` code, parent and currency. Never a balance column (`op`, `dr`, `cr`, `end`), the entity's name, the source file's
name or the period: the payload's rows are projected onto the allowed keys the moment they are parsed, and the rest of each row is
dropped. Every name that names a person or a company other than the association is replaced by its generic name from OVERRIDES
(code to name, fixed at the build, reviewed by code); the script fails if a listed code is missing, and the original names appear
nowhere in the repository.

The classification columns are provisional (for the accountant): `chart_family` (INCOME, EXPENSE or COST, only on the result
accounts; 511 and what hangs from it are COST, the rest of family 5 EXPENSE, ASOC338 L20617; the first digit decides for assets,
liabilities and equity) and `result_section` (41 GROSS_SALES, 42 FINANCIAL_INCOME, 43 and 44 OTHER_INCOME, 511 COST_OF_SALES,
512 and 513 OPERATING_EXPENSES, 52 FINANCIAL_EXPENSES; the roots 4 and 5 and the group 51 have none).

The script prints counts only, never a row, and refuses to write when the counts differ from the source's (192 accounts: 57 grouping,
135 posting; codes of 1, 2, 3, 5 and 7 digits: 5, 18, 37, 94 and 38; 5 bank accounts; 35 with a `use`).

Usage, from the repository root, with the payload unpacked by `python3 -I scripts/prototype-unpack.py <dir outside the repository>`:
python3 -I scripts/asoc-chart-seed.py <dir>/core-asoc.html
"""
import csv
import json
import re
import sys
from collections import Counter
from pathlib import Path

# The only keys of a payload row that are kept. Everything else (the balance columns among it) is dropped at once.
ALLOWED = ('code', 'name', 'kind', 'group', 'bank', 'use', 'parent', 'currency')
EXPECTED = {
    'rows': 192, 'group': 57, 'posting': 135, 'bank': 5, 'use': 35,
    'lengths': {1: 5, 2: 18, 3: 37, 5: 94, 7: 38},
}
HEADER = ['code', 'name', 'role', 'parent_code', 'chart_family', 'result_section', 'use_code', 'bank']

# Generic names, by code, for every account whose name names a person, a company other than the association, or a bank.
# Fixed at the build; the original names are in no file of the repository. 51213 also repairs a character the source garbled.
OVERRIDES = {
    '1110201': 'Banco A', '1110202': 'Banco B', '1110205': 'Banco C', '1110206': 'Banco A cuenta 2', '1110207': 'Banco D',
    '1120102': 'Cuenta por cobrar asociado A',
    '11202': 'Cuenta por Cobrar Empleador', '1120201': 'Empleador',
    '11203': 'Cuenta por Cobrar Empresa relacionada', '1120301': 'Empresa relacionada préstamos',
    '1120302': 'Empresa relacionada cuotas', '1120303': 'Reintegros Empresa relacionada',
    '1120304': 'Cuenta por cobrar Empresa relacionada',
    '11208': 'Empleador descuento en Nómina', '1120801': 'Empleador descuento en Nóminas',
    '11210': 'Cuenta por Cobrar Especial Empresa relacionada', '1121001': 'Cuentas por Cobrar Especial Empresa relacionada',
    '11211': 'Cuenta por cobrar asociado B', '1121101': 'Cuenta por cobrar asociado B',
    '11212': 'Cuenta por cobrar asociado C', '11213': 'Cuenta por cobrar asociado D',
    '13101': 'Inversión en empresa A', '13102': 'Inversiones en Empresa relacionada', '13104': 'Otras Inversiones Empresa relacionada',
    '13105': 'Inversiones Banco E', '13106': 'Inversión Banco D',
    '211': 'Cuenta por Pagar Empleador', '21101': 'Cuentas por Pagar Empleador', '21102': 'Devoluciones al empleador',
    '212': 'CUENTAS POR PAGAR EMPRESA RELACIONADA', '21201': 'Cuentas por pagar Empresa relacionada',
    '21203': 'Empresa relacionada desc planilla', '21416': 'CK PEND. DE ENTREGAR EMPLEADOR',
    '2141101': 'Consultor externo A',
    '312': 'Aporte patronal del empleador',
    '332': 'Ayuda económica asociado E', '333': 'Ayuda económica asociado F',
    '5121101': 'Amortizacion inversión empresa A', '51213': 'Papelería y útiles de Oficina',
}

KIND_FAMILY = {'Ingreso': 'INCOME', 'Gasto': 'EXPENSE'}


def read_rows(path):
    """The accounts of the payload's `<!--ASBAL:{...}-->` block, projected onto ALLOWED (ASOC338 L43432)."""
    text = Path(path).read_text(encoding='utf-8')
    marker = text.find('<!--ASBAL:')
    if marker < 0:
        raise SystemExit('refused: no ASBAL block in the payload')
    body = text[marker + len('<!--ASBAL:'):]
    document, _ = json.JSONDecoder().raw_decode(body)
    rows = [{key: row[key] for key in ALLOWED} for row in document['rows']]
    del document  # the entity, the period, the source and every balance go with it
    return rows


def classify(code, kind):
    """(chart_family, result_section) of an account by its code and kind: provisional, for the accountant."""
    if code[0] not in '45':
        return '', ''
    family = 'COST' if code.startswith('511') else KIND_FAMILY[kind]
    if code in ('4', '5', '51'):
        return family, ''
    for prefix, section in (
        ('41', 'GROSS_SALES'), ('42', 'FINANCIAL_INCOME'), ('43', 'OTHER_INCOME'), ('44', 'OTHER_INCOME'),
        ('511', 'COST_OF_SALES'), ('512', 'OPERATING_EXPENSES'), ('513', 'OPERATING_EXPENSES'), ('52', 'FINANCIAL_EXPENSES'),
    ):
        if code.startswith(prefix):
            return family, section
    raise SystemExit(f'refused: no section for the result account {code}')


def build(rows, overrides=OVERRIDES, expected=EXPECTED):
    """The CSV rows, in code order (a parent's code is a prefix of its children's), after the source's own checks."""
    by_code = {row['code']: row for row in rows}
    if len(by_code) != len(rows):
        raise SystemExit('refused: a code appears twice')
    missing = sorted(set(overrides) - set(by_code))
    if missing:
        raise SystemExit(f'refused: the override table names {len(missing)} codes the source does not have')
    counts = {
        'rows': len(rows),
        'group': sum(1 for r in rows if r['group']),
        'posting': sum(1 for r in rows if not r['group']),
        'bank': sum(1 for r in rows if r['bank']),
        'use': sum(1 for r in rows if r['use']),
    }
    lengths = dict(Counter(len(r['code']) for r in rows))
    for key, value in counts.items():
        if value != expected[key]:
            raise SystemExit(f'refused: {key} is {value}, the source has {expected[key]}')
    if lengths != expected['lengths']:
        raise SystemExit('refused: the code lengths differ from the source')
    if {r['currency'] for r in rows} != {'GTQ'}:
        raise SystemExit('refused: an account is not in GTQ')
    for row in rows:
        if not re.fullmatch(r'[1-5][0-9]*', row['code']):
            raise SystemExit('refused: a code is not digits of families 1 to 5')
        parent = row['parent']
        if len(row['code']) == 1:
            if parent:
                raise SystemExit('refused: a root has a parent')
        elif parent not in by_code or not by_code[parent]['group'] or not row['code'].startswith(parent):
            raise SystemExit('refused: a parent is missing, is not a grouping account or is not a prefix of its child')
    out = []
    for code in sorted(by_code):
        row = by_code[code]
        family, section = classify(code, row['kind'])
        out.append([
            code, overrides.get(code, row['name']).strip(), 'GROUP' if row['group'] else 'POSTING', row['parent'] or '',
            family, section, row['use'] or '', 'true' if row['bank'] else 'false',
        ])
    return out


def main(argv):
    if len(argv) != 2:
        print(__doc__.strip().splitlines()[-1], file=sys.stderr)
        return 2
    rows = build(read_rows(argv[1]))
    target = Path(__file__).resolve().parent.parent / 'db' / 'seeds' / 'data' / 'asoc_chart.csv'
    with open(target, 'w', encoding='utf-8', newline='') as f:
        writer = csv.writer(f, lineterminator='\n')
        writer.writerow(HEADER)
        writer.writerows(rows)
    families = Counter(r[4] for r in rows)
    print(f"{target.name}: {len(rows)} accounts; chart_family {dict(families)}; {len(OVERRIDES)} names replaced")
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv))
