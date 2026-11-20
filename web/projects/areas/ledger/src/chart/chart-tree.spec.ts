import {
  type Account,
  allExpandable,
  ancestorsOf,
  buildTree,
  firstPosting,
  childLength,
  isAutomatic,
  lineCountOf,
  proposeCode,
  naturalBalance,
  netBalance,
  normalise,
  visibleRows
} from './chart-tree';

let next = 0;
function account(code: string, name: string, parent: Account | null, overrides: Partial<Account> = {}): Account {
  next += 1;
  return {
    id: `id-${code}`,
    code,
    name,
    parentId: parent?.id ?? null,
    level: [1, 2, 3, 5, 7, 9].indexOf(code.length) + 1,
    family: 'ASSET',
    role: code.length === 9 ? 'POSTING' : 'GROUP',
    status: 'ACTIVE',
    currency: 'GTQ',
    budgetable: false,
    requireCostCenter: false,
    requireBusinessLine: false,
    requireProject: false,
    sourceNote: null,
    lineCount: 0,
    origin: 'OFFICIAL',
    version: 1,
    createdAt: '2026-11-12T15:00:00Z',
    createdBy: null,
    updatedAt: '2026-11-12T15:00:00Z',
    updatedBy: null,
    ...overrides
  };
}

const root = account('1', 'ACTIVO', null);
const current = account('11', 'ACTIVO CORRIENTE', root);
const cash = account('111', 'CAJA Y BANCOS', current);
const cashGroup = account('11101', 'Caja', cash);
const store = account('1110101', 'Caja General', cashGroup);
const storeCash = account('111010101', 'Caja Tienda', store);
const bank = account('11102', 'Bancos', cash);
const bankAccount = account('1110201', 'Banco Industrial', bank, { role: 'POSTING' });
const chart = [root, current, cash, cashGroup, store, storeCash, bank, bankAccount];

describe('chart tree', () => {
  const tree = buildTree(chart);

  it('hangs each account from its parent, in the order the API sent', () => {
    expect(tree.roots.map((a) => a.code)).toEqual(['1']);
    expect(tree.children.get(cash.id)?.map((a) => a.code)).toEqual(['11101', '11102']);
  });

  it('treats an account whose parent is outside the list as a root', () => {
    expect(buildTree([cashGroup, store]).roots.map((a) => a.code)).toEqual(['11101']);
  });

  it('finds the first posting account and its path (TC-COA-002-01)', () => {
    expect(firstPosting(tree)?.code).toBe('111010101');
    expect(ancestorsOf(tree, storeCash.id).map((id) => tree.byId.get(id)?.code)).toEqual(['1', '11', '111', '11101', '1110101']);
  });

  it('shows the roots and the children of expanded accounts only', () => {
    expect(visibleRows(tree, new Set(), '').map((r) => r.account.code)).toEqual(['1']);
    const rows = visibleRows(tree, new Set([root.id, current.id]), '');
    expect(rows.map((r) => [r.account.code, r.level, r.expanded])).toEqual([
      ['1', 1, true],
      ['11', 2, true],
      ['111', 3, false]
    ]);
    expect(rows[2].childCount).toBe(2);
  });

  it('expands everything with "Desplegar todo"', () => {
    expect(visibleRows(tree, allExpandable(tree), '')).toHaveLength(chart.length);
  });

  it('keeps the ancestors of a match and expands them (TC-COA-002-09)', () => {
    const rows = visibleRows(tree, new Set(), 'tienda');
    expect(rows.map((r) => r.account.code)).toEqual(['1', '11', '111', '11101', '1110101', '111010101']);
    expect(rows.slice(0, -1).every((r) => r.expanded)).toBe(true);
  });

  it('ignores case and accents in the search (TC-COA-002-09)', () => {
    const plain = visibleRows(tree, new Set(), 'caja').map((r) => r.id);
    expect(visibleRows(tree, new Set(), 'CAJA').map((r) => r.id)).toEqual(plain);
    expect(visibleRows(tree, new Set(), 'cája').map((r) => r.id)).toEqual(plain);
    expect(normalise('OPERACIÓN')).toBe('operacion');
  });

  it('matches the code too', () => {
    expect(visibleRows(tree, new Set(), '11102').map((r) => r.account.code)).toEqual(['1', '11', '111', '11102', '1110201']);
  });

  it('marks a posting account with any "exigir" setting as automatic', () => {
    expect(isAutomatic(storeCash)).toBe(false);
    expect(isAutomatic({ ...storeCash, requireProject: true })).toBe(true);
    expect(isAutomatic({ ...cash, requireProject: true })).toBe(false);
    expect(isAutomatic({ ...storeCash, defaultCostCenter: { id: 'c', code: '01', name: 'Administración', active: true } })).toBe(true);
  });

  it('adds up the posting accounts under a grouping account, and keeps a posting account to itself (P1)', () => {
    const net = new Map([
      ['111010101', 12500],
      ['1110201', -2500],
      ['211010101', -9999]
    ]);
    expect(netBalance(storeCash, net)).toBe(12500);
    expect(netBalance(bankAccount, net)).toBe(-2500);
    expect(netBalance(cash, net)).toBe(10000);
    expect(netBalance(root, net)).toBe(10000);
    expect(netBalance(account('112', 'CUENTAS POR COBRAR', current), net)).toBe(0);
  });

  it('counts the lines of a posting account, and of everything under a grouping account', () => {
    const counted = buildTree([
      root,
      current,
      cash,
      cashGroup,
      store,
      { ...storeCash, lineCount: 3 },
      bank,
      { ...bankAccount, lineCount: 2 }
    ]);
    const byCode = (code: string): Account => [...counted.byId.values()].find((a) => a.code === code)!;
    expect(lineCountOf(byCode('111010101'), counted)).toBe(3);
    expect(lineCountOf(byCode('1110101'), counted)).toBe(3);
    expect(lineCountOf(byCode('111'), counted)).toBe(5);
    expect(lineCountOf(byCode('11102'), counted)).toBe(2);
  });

  it('knows the code length of the level below', () => {
    expect([1, 2, 3, 5, 7].map((n) => childLength('1'.repeat(n)))).toEqual([2, 3, 5, 7, 9]);
    expect(childLength('111010101')).toBeNull();
  });

  it('proposes the largest suffix plus one, or the first free code (UC-COA-005 step 2)', () => {
    expect(proposeCode(store, tree)).toBe('111010102');
    expect(proposeCode(bank, tree)).toBe('1110202');
    expect(proposeCode(storeCash, tree)).toBeNull();
    // Under a parent with no sub-account of the next level: 01.
    const tyres = account('11302', 'Inventarios', cash);
    const skipped = account('113020201', 'Llantas', tyres);
    const withSkip = buildTree([...chart, tyres, skipped]);
    // 1130201 is free; 1130202 would be the beginning of 113020201, so after 1130201 the next free one is 1130203.
    expect(proposeCode(tyres, withSkip)).toBe('1130201');
    const taken = account('1130201', 'Uno', tyres);
    expect(proposeCode(tyres, buildTree([...chart, tyres, skipped, taken]))).toBe('1130203');
    // When the largest suffix is 99, the first free one.
    const full = account('111010199', 'Última', store);
    expect(proposeCode(store, buildTree([...chart, full]))).toBe('111010102');
  });

  it('shows a balance on the side the family keeps it', () => {
    expect(naturalBalance(storeCash, 12500)).toBe(12500);
    expect(naturalBalance({ ...storeCash, family: 'LIABILITY' }, -9999)).toBe(9999);
    expect(naturalBalance({ ...storeCash, family: 'INCOME' }, 500)).toBe(-500);
    expect(naturalBalance({ ...storeCash, family: 'EXPENSE' }, 500)).toBe(500);
  });
});
