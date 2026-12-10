import { describe, expect, it } from 'vitest';
import type { CashFlowActivityFigure, CashFlowFigure, CashFlowMonth, CashFlowResponse } from '@bba/api';
import { buildRows, unbalancedMonths, unclassifiedAmount } from './cash-flow-rows';

const figure = (inflow: number, outflow: number): CashFlowFigure => ({ inflow, outflow, net: inflow - outflow });
const ZERO = figure(0, 0);

const activity = (name: CashFlowActivityFigure['activity'], rubros: [string, string, number, number][]): CashFlowActivityFigure => {
  const inflow = rubros.reduce((sum, rubro) => sum + rubro[2], 0);
  const outflow = rubros.reduce((sum, rubro) => sum + rubro[3], 0);
  return {
    activity: name,
    inflow,
    outflow,
    net: inflow - outflow,
    rubros: rubros.map(([code, rubroName, rubroIn, rubroOut]) => ({
      rubroId: code.toLowerCase(),
      code,
      name: rubroName,
      ...figure(rubroIn, rubroOut)
    }))
  };
};

const month = (
  number: number,
  opening: number,
  activities: CashFlowActivityFigure[],
  extra: Partial<CashFlowMonth> = {}
): CashFlowMonth => {
  const net = activities.reduce((sum, entry) => sum + entry.net, 0) + (extra.unclassified?.net ?? 0);
  return {
    month: number,
    opening,
    activities,
    unclassified: ZERO,
    openingEntries: ZERO,
    netChange: net,
    closing: opening + net,
    balanced: true,
    ...extra
  };
};

const report = (months: CashFlowMonth[]): CashFlowResponse => {
  const names: CashFlowActivityFigure['activity'][] = ['OPERACION', 'INVERSION', 'FINANCIAMIENTO'];
  const merged = names.map((name) => {
    const rubros = new Map<string, { code: string; name: string; rubroId: string; inflow: number; outflow: number }>();
    for (const entry of months)
      for (const rubro of entry.activities.find((candidate) => candidate.activity === name)?.rubros ?? []) {
        const seen = rubros.get(rubro.rubroId) ?? { ...rubro, inflow: 0, outflow: 0 };
        seen.inflow += rubro.inflow;
        seen.outflow += rubro.outflow;
        rubros.set(rubro.rubroId, seen);
      }
    const list = [...rubros.values()].map((rubro) => ({ ...rubro, net: rubro.inflow - rubro.outflow }));
    const inflow = list.reduce((sum, rubro) => sum + rubro.inflow, 0);
    const outflow = list.reduce((sum, rubro) => sum + rubro.outflow, 0);
    return { activity: name, inflow, outflow, net: inflow - outflow, rubros: list };
  });
  const sum = (pick: (entry: CashFlowMonth) => CashFlowFigure): CashFlowFigure =>
    figure(
      months.reduce((total, entry) => total + pick(entry).inflow, 0),
      months.reduce((total, entry) => total + pick(entry).outflow, 0)
    );
  const last = months[months.length - 1];
  return {
    year: 2026,
    fromMonth: months[0].month,
    toMonth: last.month,
    preliminary: true,
    method: 'DIRECT',
    cashAccounts: [],
    months,
    totals: {
      opening: months[0].opening,
      activities: merged,
      unclassified: sum((entry) => entry.unclassified),
      openingEntries: sum((entry) => entry.openingEntries),
      netChange: months.reduce((total, entry) => total + entry.netChange, 0),
      closing: last.closing
    }
  };
};

describe('buildRows', () => {
  const march = month(3, 1_000, [
    activity('OPERACION', [
      ['COBROS', 'Cobros de clientes', 500, 0],
      ['PROV', 'Proveedores', 0, 200]
    ])
  ]);
  const april = month(4, march.closing, [
    activity('OPERACION', [['COBROS', 'Cobros de clientes', 100, 0]]),
    activity('FINANCIAMIENTO', [['PREST', 'Capital de préstamo', 400, 0]])
  ]);

  it('lists the opening, each activity with its rubros, the net change and the closing, with a figure per month and one for the range', () => {
    const rows = buildRows(report([march, april]), false);
    expect(rows.map((row) => row.key)).toEqual([
      'opening',
      'OPERACION',
      'OPERACION:cobros',
      'OPERACION:prov',
      'INVERSION',
      'FINANCIAMIENTO',
      'FINANCIAMIENTO:prest',
      'netChange',
      'closing'
    ]);
    const operating = rows.find((row) => row.key === 'OPERACION');
    expect(operating?.cells).toEqual([300, 100]);
    expect(operating?.total).toBe(400);
    expect(rows.find((row) => row.key === 'OPERACION:prov')?.cells).toEqual([-200, 0]);
    expect(rows.find((row) => row.key === 'opening')?.cells).toEqual([1_000, 1_300]);
    expect(rows.find((row) => row.key === 'closing')?.total).toBe(1_800);
  });

  it('makes outflows negative and adds the direction rows only when the gross figures are asked for', () => {
    const rows = buildRows(report([march]), true);
    const keys = rows.map((row) => row.key);
    expect(keys).toContain('OPERACION:prov:IN');
    expect(keys).toContain('OPERACION:prov:OUT');
    const out = rows.find((row) => row.key === 'OPERACION:prov:OUT');
    expect(out).toMatchObject({ kind: 'direction', direction: 'OUT', rubroId: 'prov', bucket: 'OPERACION', cells: [-200], total: -200 });
    expect(rows.find((row) => row.key === 'OPERACION:cobros:IN')?.cells).toEqual([500]);
    expect(buildRows(report([march]), false).some((row) => row.kind === 'direction')).toBe(false);
  });

  it('shows "Sin clasificar" and "Saldos de apertura" only when they hold cash in the range', () => {
    expect(buildRows(report([march]), false).some((row) => row.kind === 'unclassified' || row.kind === 'openingEntries')).toBe(false);
    const withBoth = month(3, 0, [], { unclassified: figure(0, 20), openingEntries: figure(50, 0) });
    const rows = buildRows(report([withBoth]), true);
    expect(rows.find((row) => row.key === 'unclassified')).toMatchObject({ bucket: 'SIN_CLASIFICAR', cells: [-20] });
    expect(rows.find((row) => row.key === 'openingEntries')).toMatchObject({ bucket: 'SALDOS_APERTURA', cells: [50] });
    expect(rows.find((row) => row.key === 'unclassified:OUT')).toMatchObject({ direction: 'OUT', cells: [-20] });
  });

  it('opens movements from the activity, the rubro and the two outside buckets but not from the cash rows', () => {
    const rows = buildRows(
      report([month(3, 0, [activity('OPERACION', [['COBROS', 'Cobros', 5, 0]])], { unclassified: figure(1, 0) })]),
      false
    );
    const opens = rows.filter((row) => row.bucket).map((row) => row.key);
    expect(opens).toEqual(['OPERACION', 'OPERACION:cobros', 'INVERSION', 'FINANCIAMIENTO', 'unclassified']);
  });
});

describe('the checks', () => {
  it('names the months whose books and lines disagree', () => {
    const books = report([month(1, 0, []), month(2, 0, [], { balanced: false })]);
    expect(unbalancedMonths(books)).toEqual([2]);
  });

  it('measures the unclassified cash by what came in plus what went out', () => {
    const books = report([month(1, 0, [], { unclassified: figure(30, 20) })]);
    expect(unclassifiedAmount(books)).toBe(50);
  });
});
