import { boardViewOf, detailText, flagOf, flagQuery, shortId, subjectOf } from './board-rules';

describe('the Board screen (UC-ASO-085, 087)', () => {
  it('reads the view, the subject and the flag from the address', () => {
    expect([boardViewOf(undefined), boardViewOf('bitacora'), boardViewOf('x')]).toEqual(['resumen', 'bitacora', 'resumen']);
    expect([subjectOf('ASSOCIATION_LOT'), subjectOf('loan'), subjectOf(null)]).toEqual(['ASSOCIATION_LOT', null, null]);
    expect([flagOf('si'), flagOf('no'), flagOf('x'), flagOf(undefined)]).toEqual(['si', 'no', null, null]);
    expect([flagQuery('si'), flagQuery('no'), flagQuery(null)]).toEqual([true, false, undefined]);
  });

  it('writes a row detail as short text, scalars only', () => {
    expect(detailText({ folio: 'SC-2026-000002', count: 3, nested: { a: 1 }, none: null })).toBe('folio SC-2026-000002 · count 3');
    expect(detailText({})).toBe('');
    expect(detailText({ text: 'x'.repeat(200) }, 20)).toHaveLength(20);
  });

  it('shortens an id', () => {
    expect(shortId('0193d0a0-5a00-7a10-8c01-000000000601')).toBe('0193d0a0');
    expect(shortId(null)).toBe('');
  });
});
