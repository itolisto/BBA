import { describe, expect, it } from 'vitest';
import { permissionMatrix } from './permission-matrix';

describe('permissionMatrix (AUTH-06)', () => {
  const profiles = [
    { permissions: ['journal.read', 'journal.post', 'supplier.read'] },
    { permissions: ['journal.read', 'stock.read', 'mystery.read'] }
  ];

  it("lists a resource once, with each profile's actions in column order, under its area", () => {
    expect(permissionMatrix(profiles).map((area) => [area.area, area.rows.map((row) => row.resource)])).toEqual([
      ['ledger', ['journal']],
      ['purchasing', ['supplier']],
      ['inventory', ['stock']],
      ['other', ['mystery']]
    ]);
    const journal = permissionMatrix(profiles)[0].rows[0];
    expect(journal.cells).toEqual([['read', 'post'], ['read']]);
  });

  it('leaves a profile without the resource an empty cell', () => {
    expect(permissionMatrix(profiles)[1].rows[0].cells).toEqual([['read'], []]);
  });

  it('cuts the rows and drops an area with none left', () => {
    const cut = permissionMatrix(profiles, (resource) => resource === 'stock');
    expect(cut.map((area) => area.area)).toEqual(['inventory']);
  });

  it('answers nothing for no profiles', () => {
    expect(permissionMatrix([])).toEqual([]);
  });
});
