import { boardViewOf, detailText, flagOf, flagQuery, subjectOf, subjectRoute } from './board-rules';

describe('the Board screen (UC-ASO-085, 087)', () => {
  it('reads the view, the subject and the flag from the address', () => {
    expect([boardViewOf(undefined), boardViewOf('bitacora'), boardViewOf('x')]).toEqual(['resumen', 'bitacora', 'resumen']);
    expect([subjectOf('ASSOCIATION_LOT'), subjectOf('loan'), subjectOf(null)]).toEqual(['ASSOCIATION_LOT', null, null]);
    expect([flagOf('si'), flagOf('no'), flagOf('x'), flagOf(undefined)]).toEqual(['si', 'no', null, null]);
    expect([flagQuery('si'), flagQuery('no'), flagQuery(null)]).toEqual([true, false, undefined]);
  });

  it('writes a row detail as short text from the formatter rows', () => {
    const rows = [
      { label: 'Folio', value: 'SC-2026-000002' },
      { label: 'Total', value: 'Q 30.00' }
    ];
    expect(detailText(rows)).toBe('Folio: SC-2026-000002 · Total: Q 30.00');
    expect(detailText([])).toBe('');
    expect(detailText([{ label: 'x', value: 'x'.repeat(200) }], 20)).toHaveLength(20);
  });

  it('links a subject to its page only when it has one', () => {
    expect(subjectRoute('ASSOCIATION_LOAN', 'a1')).toEqual(['/asociacion/solicitudes', 'a1']);
    expect(subjectRoute('ASSOCIATION_LOT', 'a1')).toEqual(['/asociacion/descuentos', 'a1']);
    expect(subjectRoute('ASSOCIATION_MEMBER', 'a1')).toEqual(['/asociacion/socios', 'a1']);
    expect(subjectRoute('ASSOCIATION_RATE', 'a1')).toBeNull();
    expect(subjectRoute('ASSOCIATION_LOAN', null)).toBeNull();
  });
});
