#!/usr/bin/env python3 -I
"""Tests of `scripts/asoc-chart-seed.py` (T-ASOC S1): no balance column and no entity reaches the CSV, a name of the override table
replaces the source's, a listed code the source lacks refuses the build. Run from the repository root:
python3 -I scripts/test_asoc_chart_seed.py

With ASOC_PAYLOAD=<dir>/core-asoc.html (the unpacked payload, outside the repository) it also proves that no source name of an
overridden code is in `db/seeds/data/asoc_chart.csv`; without it that one test is skipped.
"""
import csv
import importlib.util
import json
import os
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
spec = importlib.util.spec_from_file_location('seed', ROOT / 'scripts' / 'asoc-chart-seed.py')
seed = importlib.util.module_from_spec(spec)
spec.loader.exec_module(seed)

SENTINEL = 987654321
ENTITY = 'ENTIDAD SINTETICA PRUEBA'


def source_row(code, name, kind, group, parent, bank=False, use=''):
    return {'company': 'XX', 'code': code, 'name': name, 'kind': kind, 'currency': 'GTQ', 'bank': bank, 'use': use, 'group': group,
            'parent': parent, 'level': 1, 'row': 1, 'op': SENTINEL, 'dr': SENTINEL, 'cr': SENTINEL, 'end': SENTINEL}


class Seed(unittest.TestCase):
    def synthetic(self):
        return [
            source_row('1', 'ACTIVO', 'Activo', True, ''),
            source_row('11', 'Banco Sintetico', 'Activo', False, '1', bank=True, use='111020101'),
            source_row('4', 'INGRESOS', 'Ingreso', True, ''),
            source_row('41', 'Ventas', 'Ingreso', False, '4'),
            source_row('5', 'GASTOS', 'Gasto', True, ''),
            source_row('511', 'Costos', 'Gasto', False, '5'),
        ]

    def expected(self):
        return {'rows': 6, 'group': 3, 'posting': 3, 'bank': 1, 'use': 1, 'lengths': {1: 3, 2: 2, 3: 1}}

    def write_payload(self, rows):
        document = {'entity': ENTITY, 'source': 'archivo.xlsx', 'period': 'p', 'version': 'v', 'rows': rows}
        path = Path(tempfile.mkdtemp()) / 'core-asoc.html'
        path.write_text('<html>\n<!--ASBAL:' + json.dumps(document) + ':ASBAL-->\n</html>', encoding='utf-8')
        return path

    def test_no_balance_and_no_entity_reach_the_output(self):
        rows = seed.read_rows(self.write_payload(self.synthetic()))
        for row in rows:
            self.assertEqual(set(row), set(seed.ALLOWED))
        built = seed.build(rows, overrides={'11': 'Banco A'}, expected=self.expected())
        text = '\n'.join(','.join(r) for r in built)
        self.assertNotIn(str(SENTINEL), text)
        self.assertNotIn(ENTITY, text)
        self.assertNotIn('Sintetico', text)
        self.assertEqual(seed.HEADER, ['code', 'name', 'role', 'parent_code', 'chart_family', 'result_section', 'use_code', 'bank'])
        self.assertEqual([r[0] for r in built], ['1', '11', '4', '41', '5', '511'])
        self.assertIn(['11', 'Banco A', 'POSTING', '1', '', '', '111020101', 'true'], built)

    def test_classification(self):
        built = {r[0]: r for r in seed.build(seed.read_rows(self.write_payload(self.synthetic())), overrides={}, expected=self.expected())}
        self.assertEqual(built['4'][4:6], ['INCOME', ''])
        self.assertEqual(built['41'][4:6], ['INCOME', 'GROSS_SALES'])
        self.assertEqual(built['5'][4:6], ['EXPENSE', ''])
        self.assertEqual(built['511'][4:6], ['COST', 'COST_OF_SALES'])
        self.assertEqual(built['1'][4:6], ['', ''])

    def test_a_listed_code_the_source_lacks_refuses(self):
        rows = seed.read_rows(self.write_payload(self.synthetic()))
        with self.assertRaises(SystemExit):
            seed.build(rows, overrides={'999': 'X'}, expected=self.expected())

    def test_counts_that_differ_refuse(self):
        rows = seed.read_rows(self.write_payload(self.synthetic()))
        wrong = dict(self.expected(), bank=2)
        with self.assertRaises(SystemExit):
            seed.build(rows, overrides={}, expected=wrong)

    @unittest.skipUnless(os.environ.get('ASOC_PAYLOAD'), 'needs the unpacked payload (ASOC_PAYLOAD)')
    def test_no_original_name_of_an_overridden_code_is_in_the_csv(self):
        original = {r['code']: r['name'] for r in seed.read_rows(os.environ['ASOC_PAYLOAD'])}
        with open(ROOT / 'db' / 'seeds' / 'data' / 'asoc_chart.csv', encoding='utf-8', newline='') as f:
            rows = list(csv.DictReader(f))
        self.assertEqual(len(rows), 192)
        names = {r['name'].lower() for r in rows}
        for code, name in seed.OVERRIDES.items():
            if original[code].strip().lower() != name.lower():
                self.assertNotIn(original[code].strip().lower(), names, code)
        self.assertEqual(set(rows[0]), set(seed.HEADER))


if __name__ == '__main__':
    unittest.main()
