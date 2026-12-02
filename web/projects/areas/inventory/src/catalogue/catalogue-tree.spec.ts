import type { AccountResponse } from '@bba/api';
import {
  type CatalogueNode,
  accountOptions,
  allExpandable,
  ancestorsOf,
  buildCatalogue,
  ownIds,
  parentOptions,
  productsUnder,
  visibleRows
} from './catalogue-tree';

function node(path: string, name: string, overrides: Partial<CatalogueNode> = {}): CatalogueNode {
  const codes = path.split('/');
  return {
    id: `id-${path}`,
    code: codes[codes.length - 1],
    name,
    level: codes.length,
    parentId: codes.length > 1 ? `id-${codes.slice(0, -1).join('/')}` : null,
    path,
    active: true,
    inventoryAccount: null,
    salesAccount: null,
    costAccount: null,
    businessLine: null,
    effective: { inventoryAccount: null, salesAccount: null, costAccount: null, businessLine: null },
    childCount: 0,
    productCount: 0,
    version: 1,
    createdAt: '2026-12-01T15:00:00Z',
    createdBy: null,
    updatedAt: '2026-12-01T15:00:00Z',
    updatedBy: null,
    ...overrides
  } as CatalogueNode;
}

const nodes = [
  node('AB', 'Abarrotes', { productCount: 1 }),
  node('AB/BEB', 'Bebidas', { productCount: 3 }),
  node('AB/BEB/AGU', 'Aguas', { productCount: 2 }),
  node('AB/PAN', 'Panadería'),
  node('SO', 'Souvenirs'),
  node('SO/PRO', 'Promocionales', { active: false })
];

describe('catalogue tree', () => {
  const tree = buildCatalogue(nodes);

  it('hangs each node under its parent in the order the API sent', () => {
    expect(tree.roots.map((n) => n.code)).toEqual(['AB', 'SO']);
    expect(tree.children.get('id-AB')?.map((n) => n.code)).toEqual(['BEB', 'PAN']);
    expect(ancestorsOf(tree, 'id-AB/BEB/AGU')).toEqual(['id-AB', 'id-AB/BEB']);
  });

  it('shows the roots, and the children of an expanded node', () => {
    expect(visibleRows(tree, new Set(), '').map((r) => r.node.path)).toEqual(['AB', 'SO']);
    const rows = visibleRows(tree, new Set(['id-AB']), '');
    expect(rows.map((r) => [r.node.path, r.level, r.expandable, r.expanded])).toEqual([
      ['AB', 1, true, true],
      ['AB/BEB', 2, true, false],
      ['AB/PAN', 2, false, false],
      ['SO', 1, true, false]
    ]);
  });

  it('finds by code or name without accents, with the ancestors open', () => {
    expect(visibleRows(tree, new Set(), 'panaderia').map((r) => r.node.path)).toEqual(['AB', 'AB/PAN']);
    expect(visibleRows(tree, new Set(), 'agu').map((r) => r.node.path)).toEqual(['AB', 'AB/BEB', 'AB/BEB/AGU']);
  });

  it('keeps one class', () => {
    expect(visibleRows(tree, allExpandable(tree), '', 'SO').map((r) => r.node.path)).toEqual(['SO', 'SO/PRO']);
  });

  it('adds up the products under a node', () => {
    expect(productsUnder(tree, 'id-AB')).toBe(6);
    expect(productsUnder(tree, 'id-SO')).toBe(0);
  });

  it('offers as parents the active classes and families only', () => {
    expect(parentOptions(nodes).map((o) => o.code)).toEqual(['AB', 'AB/BEB', 'AB/PAN', 'SO']);
  });

  it('offers the active posting accounts of one family, and keeps the stored one', () => {
    const account = (id: string, family: string, overrides: Partial<AccountResponse> = {}): AccountResponse =>
      ({ id, code: id, name: id, family, role: 'POSTING', status: 'ACTIVE', ...overrides }) as AccountResponse;
    const accounts = [
      account('113010201', 'ASSET'),
      account('411010101', 'INCOME'),
      account('1130102', 'ASSET', { role: 'GROUP' }),
      account('113010101', 'ASSET', { status: 'INACTIVE' })
    ];
    expect(accountOptions(accounts, 'ASSET').map((o) => o.value)).toEqual(['113010201']);
    expect(accountOptions(accounts, 'ASSET', '113010101').map((o) => o.value)).toEqual(['113010201', '113010101']);
  });

  it('reads a node own references as ids', () => {
    const named = node('IN', 'Insumos', { salesAccount: { id: 's', code: '411010101', name: 'Ventas' } });
    expect(ownIds(named)).toEqual({ inventoryAccountId: null, salesAccountId: 's', costAccountId: null, businessLineId: null });
  });
});
