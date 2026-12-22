import { describe, expect, it } from 'vitest';
import type { CashFlowMapRow, CashFlowRubroResponse } from '@bba/api';
import {
  allExpandable,
  buildMapTree,
  isRubroCode,
  isUnclassified,
  mapFilterOf,
  rubroChanges,
  rubroCodeFrom,
  unclassifiedCount,
  visibleMapRows
} from './cash-flow-map-rules';

const rubro = (name: string): NonNullable<CashFlowMapRow['effective']> => ({
  rubroId: name,
  code: name.toUpperCase(),
  name,
  activity: 'OPERACION',
  inheritedFrom: null
});

function row(code: string, parentId: string | null, role: 'GROUP' | 'POSTING', extra: Partial<CashFlowMapRow> = {}): CashFlowMapRow {
  return {
    accountId: code,
    code,
    name: `Cuenta ${code}`,
    role,
    level: code.length,
    status: 'ACTIVE',
    parentId,
    cash: false,
    own: null,
    effective: null,
    ...extra
  };
}

const ROWS: CashFlowMapRow[] = [
  row('1', null, 'GROUP'),
  row('11', '1', 'GROUP'),
  row('111', '11', 'GROUP', { cash: true }),
  row('111010101', '111', 'POSTING', { cash: true }),
  row('112', '11', 'GROUP', { own: { rubroId: 'clientes', version: 1 }, effective: rubro('clientes') }),
  row('112010101', '112', 'POSTING', { effective: { ...rubro('clientes'), inheritedFrom: '112' } }),
  row('113010101', '11', 'POSTING')
];

describe('the map tree', () => {
  const tree = buildMapTree(ROWS);

  it('shows the roots, and the sub-accounts of the groups that are open', () => {
    expect(visibleMapRows(tree, new Set(), '', 'all').map((entry) => entry.id)).toEqual(['1']);
    expect(visibleMapRows(tree, new Set(['1', '11']), '', 'all').map((entry) => entry.id)).toEqual(['1', '11', '111', '112', '113010101']);
    expect(visibleMapRows(tree, allExpandable(tree), '', 'all')).toHaveLength(7);
  });

  it('searches by code or name with their ancestors, ignoring accents', () => {
    expect(visibleMapRows(tree, new Set(), '112010', 'all').map((entry) => entry.id)).toEqual(['1', '11', '112', '112010101']);
    expect(visibleMapRows(tree, new Set(), 'CUÉNTA 113', 'all').map((entry) => entry.id)).toEqual(['1', '11', '113010101']);
  });

  it('keeps what has a rubro of its own, or the posting accounts left unclassified, never the cash', () => {
    expect(visibleMapRows(tree, new Set(), '', 'own').map((entry) => entry.id)).toEqual(['1', '11', '112']);
    expect(visibleMapRows(tree, new Set(), '', 'sin-rubro').map((entry) => entry.id)).toEqual(['1', '11', '113010101']);
  });

  it('counts the posting accounts the statement cannot classify', () => {
    expect(ROWS.filter(isUnclassified).map((entry) => entry.code)).toEqual(['113010101']);
    expect(unclassifiedCount(ROWS)).toBe(1);
  });
});

describe('the filter in the URL', () => {
  it('falls back to every account for a value it does not know', () => {
    expect(mapFilterOf('sin-rubro')).toBe('sin-rubro');
    expect(mapFilterOf('own')).toBe('own');
    expect(mapFilterOf('otra')).toBe('all');
    expect(mapFilterOf(undefined)).toBe('all');
  });
});

describe('a rubro', () => {
  const current: CashFlowRubroResponse = {
    id: 'a',
    version: 3,
    code: 'COBROS',
    name: 'Cobros de clientes',
    activity: 'OPERACION',
    active: true,
    mappedAccounts: 1
  };

  it('proposes its code from the name', () => {
    expect(rubroCodeFrom('Cobros de clientes')).toBe('COBROS_DE_CLIENTES');
    expect(rubroCodeFrom('  Pago a proveedores (nacional) ')).toBe('PAGO_A_PROVEEDORES_NACIONAL');
    expect(rubroCodeFrom('Préstamo')).toBe('PRESTAMO');
    expect(rubroCodeFrom('2024 anticipos')).toBe('ANTICIPOS');
    expect(rubroCodeFrom('')).toBe('');
    expect(isRubroCode(rubroCodeFrom('Intereses y comisiones bancarias de largo plazo del año'))).toBe(true);
  });

  it('takes a code of capitals, digits and underscores that starts with a letter', () => {
    expect(isRubroCode('COBROS')).toBe(true);
    expect(isRubroCode('SEGUROS_2')).toBe(true);
    expect(isRubroCode('A')).toBe(false);
    expect(isRubroCode('2COBROS')).toBe(false);
    expect(isRubroCode('cobros')).toBe(false);
    expect(isRubroCode('A'.repeat(31))).toBe(false);
  });

  it('sends only what changed, nothing when nothing did', () => {
    expect(rubroChanges(current, { name: ' Cobros de clientes ', activity: 'OPERACION', active: true })).toEqual({});
    expect(rubroChanges(current, { name: 'Cobros', activity: 'INVERSION', active: false })).toEqual({
      name: 'Cobros',
      activity: 'INVERSION',
      active: false
    });
  });
});
