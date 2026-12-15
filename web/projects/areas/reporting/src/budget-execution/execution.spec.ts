import { executionQuery, runsOf, viewOf, viewParam } from './execution';

describe('viewOf', () => {
  it('reads the tab from the address and falls back to the groups', () => {
    expect(viewOf('celdas')).toBe('CELLS');
    expect(viewOf('alertas')).toBe('ALERTS');
    expect(viewOf('anterior')).toBe('HISTORY');
    expect(viewOf('grupos')).toBe('GROUPS');
    expect(viewOf(undefined)).toBe('GROUPS');
    expect(viewOf('otra')).toBe('GROUPS');
    expect(viewParam('HISTORY')).toBe('anterior');
  });
});

describe('executionQuery', () => {
  const id = '0193b1c2-1111-7222-8333-444455556666';
  const none = { centro: null, linea: null, grupo: null, cuenta: null };

  it('asks for the year, the months and the view alone when nothing filters', () => {
    expect(executionQuery(2026, 1, 11, 'GROUPS', none)).toEqual({ year: 2026, fromMonth: 1, toMonth: 11, view: 'GROUPS' });
  });

  it('sends the ids, "none" for "Sin asignar", a known group and an account', () => {
    expect(executionQuery(2026, 1, 12, 'CELLS', { centro: id, linea: 'none', grupo: 'ASSET', cuenta: id })).toEqual({
      year: 2026,
      fromMonth: 1,
      toMonth: 12,
      view: 'CELLS',
      costCenterId: id,
      businessLineId: 'none',
      group: 'ASSET',
      accountId: id
    });
  });

  it('drops what the API would refuse', () => {
    expect(executionQuery(2026, 1, 12, 'ALERTS', { centro: 'x', linea: undefined, grupo: 'OTHER', cuenta: '1' })).toEqual({
      year: 2026,
      fromMonth: 1,
      toMonth: 12,
      view: 'ALERTS'
    });
  });
});

describe('runsOf', () => {
  it('cuts the rows into runs of one group, in order', () => {
    const rows = [
      { group: 'A', n: 1 },
      { group: 'A', n: 2 },
      { group: 'B', n: 3 },
      { group: 'A', n: 4 }
    ];
    expect(runsOf(rows).map((run) => [run.group, run.rows.map((r) => r.n)])).toEqual([
      ['A', [1, 2]],
      ['B', [3]],
      ['A', [4]]
    ]);
    expect(runsOf([])).toEqual([]);
  });
});
