import { groupSeries } from './series-groups';

const rows = [
  { type: 'DI', lastValue: 3, lastNumber: 'DI-2026-000003' },
  { type: 'OC', lastValue: 0, lastNumber: null },
  { type: 'ZZ', lastValue: 0, lastNumber: null },
  { type: 'AEM', lastValue: 0, lastNumber: null }
];
const names: Record<string, string> = { DI: 'Partida de diario', OC: 'Orden de compra', ZZ: 'Tipo nuevo', AEM: 'Anticipo a empleado' };
const name = (type: string) => names[type] ?? type;

describe('the number series by module', () => {
  it('puts each type under its module and the unknown ones under "other"', () => {
    expect(groupSeries(rows, '', name).map((section) => [section.id, section.rows.map((row) => row.type)])).toEqual([
      ['entries', ['DI']],
      ['purchasing', ['OC', 'AEM']],
      ['other', ['ZZ']]
    ]);
  });

  it('searches the code, the Spanish name and the last number, ignoring accents', () => {
    expect(groupSeries(rows, 'orden', name).flatMap((section) => section.rows.map((row) => row.type))).toEqual(['OC']);
    expect(groupSeries(rows, 'anticipo', name).flatMap((section) => section.rows.map((row) => row.type))).toEqual(['AEM']);
    expect(groupSeries(rows, '000003', name).flatMap((section) => section.rows.map((row) => row.type))).toEqual(['DI']);
    expect(groupSeries(rows, 'nada que coincida', name)).toEqual([]);
  });
});
