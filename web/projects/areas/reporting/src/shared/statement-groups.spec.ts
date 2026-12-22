import { looseRows, rowsOfGroup } from './statement-groups';

describe('the income statement named rows (BR-FIN-017)', () => {
  const section = {
    rows: [{ code: '411010101' }, { code: '411020101' }, { code: '411090101' }],
    groups: [{ key: 'GOODS_SALES' }, { key: 'SERVICE_INCOME' }, { key: 'OTHER_SALES' }]
  };

  it('puts each account under the named row whose prefix it carries', () => {
    expect(rowsOfGroup(section, 'GOODS_SALES').map((row) => row.code)).toEqual(['411010101']);
    expect(rowsOfGroup(section, 'SERVICE_INCOME').map((row) => row.code)).toEqual(['411020101']);
  });

  it('puts the rest under the "other" row', () => {
    expect(rowsOfGroup(section, 'OTHER_SALES').map((row) => row.code)).toEqual(['411090101']);
  });

  it('leaves no account loose when the section has named rows', () => {
    expect(looseRows(section)).toEqual([]);
    expect(looseRows({ rows: [{ code: '1' }] }).length).toBe(1);
  });
});
