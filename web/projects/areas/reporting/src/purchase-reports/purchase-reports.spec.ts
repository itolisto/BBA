import { chosenBranch, fold, historyFrom, matchSuppliers, plusDays, plusYears, purchaseRangeProblem } from './purchase-reports';

describe('the purchase reports (slice 17-rest)', () => {
  it('adds years and days as the API does', () => {
    expect(plusYears('2026-11-17', 3)).toBe('2029-11-17');
    expect(plusYears('2024-02-29', 3)).toBe('2027-02-28');
    expect(plusDays('2026-03-01', -1)).toBe('2026-02-28');
    expect(plusDays('2026-12-31', 1)).toBe('2027-01-01');
  });

  it('names the range the API would refuse (UC-INV-038 E2, UC-INV-039 E2)', () => {
    expect(purchaseRangeProblem('2026-11-18', '2026-11-17')).toBe('order');
    expect(purchaseRangeProblem('2023-11-17', '2026-11-17')).toBeNull();
    expect(purchaseRangeProblem('2023-11-16', '2026-11-17')).toBe('threeYears');
    expect(purchaseRangeProblem('2026-11-17', '2026-11-17')).toBeNull();
  });

  it('opens the history on the 90 days to today', () => {
    expect(historyFrom('2026-11-17')).toBe('2026-08-20');
  });

  it('searches the suppliers on screen by name or NIT, ignoring case and accents', () => {
    const rows = [
      { supplier: { name: 'Ferretería Ñandú, S.A.', nit: '1234567' } },
      { supplier: { name: 'Distribuidora Central', nit: null } }
    ];
    expect(fold('ÁÉÍÓÚÜ Ñ')).toBe('aeiouu ñ');
    expect(matchSuppliers(rows, 'ferreteria')).toEqual([rows[0]]);
    expect(matchSuppliers(rows, 'ÑANDU')).toEqual([rows[0]]);
    expect(matchSuppliers(rows, '4567')).toEqual([rows[0]]);
    expect(matchSuppliers(rows, '  ')).toEqual(rows);
    expect(matchSuppliers(rows, 'nada')).toEqual([]);
  });

  it("opens the replenishment on the URL's branch, else the first by code (UC-INV-037 step 1)", () => {
    const branches = [
      { id: 'b', code: '0201' },
      { id: 'a', code: '0101' }
    ];
    expect(chosenBranch(branches, undefined)?.id).toBe('a');
    expect(chosenBranch(branches, 'b')?.id).toBe('b');
    expect(chosenBranch(branches, 'gone')?.id).toBe('a');
    expect(chosenBranch([], undefined)).toBeNull();
  });
});
