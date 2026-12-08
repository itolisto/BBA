import type { AccountResponse, ItemClassResponse } from '@bba/api';
import type { ComboOption, TreeRow } from '@bba/ui';

export type CatalogueNode = ItemClassResponse;

/** The three accounts a node or an item names (BR-INV-015), with the family each must be in and the request field that names it. */
export const ACCOUNT_KINDS = [
  { key: 'inventoryAccount', field: 'inventoryAccountId', family: 'ASSET' },
  { key: 'salesAccount', field: 'salesAccountId', family: 'INCOME' },
  { key: 'costAccount', field: 'costAccountId', family: 'COST' }
] as const;
export type AccountKey = (typeof ACCOUNT_KINDS)[number]['key'];
export type AccountField = (typeof ACCOUNT_KINDS)[number]['field'];

/** A catalogue has three levels: class, family, subfamily (BR-INV-014). */
export const MAX_LEVEL = 3;

/** One row of the catalogue tree as the screen shows it (UC-INV-012 step 6). */
export interface CatalogueRow extends TreeRow {
  readonly node: CatalogueNode;
}

/** The nodes, indexed for the tree. Built once per load. */
export interface CatalogueTree {
  readonly roots: readonly CatalogueNode[];
  readonly children: ReadonlyMap<string, readonly CatalogueNode[]>;
  readonly byId: ReadonlyMap<string, CatalogueNode>;
}

/**
 * Builds the tree from `parentId` (UC-INV-012). The API answers in `path` order, in which a parent comes before its children, so
 * children keep the order they arrive in. A node whose parent is not in the list is a root.
 */
export function buildCatalogue(nodes: readonly CatalogueNode[]): CatalogueTree {
  const byId = new Map(nodes.map((node) => [node.id, node]));
  const children = new Map<string, CatalogueNode[]>();
  const roots: CatalogueNode[] = [];
  for (const node of nodes) {
    const parent = node.parentId ? byId.get(node.parentId) : undefined;
    if (!parent) {
      roots.push(node);
      continue;
    }
    const siblings = children.get(parent.id) ?? [];
    siblings.push(node);
    children.set(parent.id, siblings);
  }
  return { roots, children, byId };
}

/** Lower case without accents, so "PANADERÍA" and "panaderia" are the same search. */
export function normalise(text: string): string {
  return text
    .normalize('NFD')
    .replace(/\p{Diacritic}/gu, '')
    .toLowerCase()
    .trim();
}

/** The ids from the root down to the node's parent. */
export function ancestorsOf(tree: CatalogueTree, id: string): string[] {
  const path: string[] = [];
  let current = tree.byId.get(id);
  while (current?.parentId && tree.byId.has(current.parentId)) {
    path.unshift(current.parentId);
    current = tree.byId.get(current.parentId);
  }
  return path;
}

/** The nodes of a class: the class itself and everything under it, by the class's path. */
function inClass(node: CatalogueNode, classPath: string | null): boolean {
  return classPath === null || node.path === classPath || node.path.startsWith(`${classPath}/`);
}

/**
 * The rows to show, in order. Without a search: the roots and the children of every expanded node. With a search: the nodes whose
 * code or name contains the text (ignoring case and accents), with their ancestors, all expanded. `classPath` keeps one class.
 */
export function visibleRows(
  tree: CatalogueTree,
  expanded: ReadonlySet<string>,
  search: string,
  classPath: string | null = null
): CatalogueRow[] {
  const query = normalise(search);
  let keep: Set<string> | null = null;
  if (query) {
    keep = new Set<string>();
    for (const node of tree.byId.values()) {
      if (normalise(node.code).includes(query) || normalise(node.name).includes(query)) {
        keep.add(node.id);
        for (const ancestor of ancestorsOf(tree, node.id)) keep.add(ancestor);
      }
    }
  }
  const rows: CatalogueRow[] = [];
  const walk = (nodes: readonly CatalogueNode[], level: number): void => {
    for (const node of nodes) {
      if (!inClass(node, classPath)) continue;
      if (keep && !keep.has(node.id)) continue;
      const children = tree.children.get(node.id) ?? [];
      const shown = keep ? children.filter((child) => keep.has(child.id)) : children;
      const isExpanded = keep ? shown.length > 0 : expanded.has(node.id);
      rows.push({ id: node.id, level, expandable: shown.length > 0, expanded: isExpanded, node });
      if (isExpanded) walk(shown, level + 1);
    }
  };
  walk(tree.roots, 1);
  return rows;
}

/** Every node with children: "Desplegar todo". */
export function allExpandable(tree: CatalogueTree): Set<string> {
  return new Set([...tree.children.keys()]);
}

/** The products on a node and on every node under it, for the rail's counts. */
export function productsUnder(tree: CatalogueTree, id: string): number {
  const node = tree.byId.get(id);
  if (!node) return 0;
  return (tree.children.get(id) ?? []).reduce((sum, child) => sum + productsUnder(tree, child.id), node.productCount);
}

/**
 * The nodes a new node may hang from (UC-INV-013 E4): active, and not a subfamily. In tree order, the path as the code, so the
 * picker shows where each one sits.
 */
export function parentOptions(nodes: readonly CatalogueNode[]): ComboOption[] {
  return nodes
    .filter((node) => node.active && node.level < MAX_LEVEL)
    .map((node) => ({ value: node.id, code: node.path, label: node.name }));
}

/**
 * The accounts a node or an item may name for one kind (BR-INV-015): active posting accounts of the kind's family (inventory in
 * assets, sales in income, cost in costs). The API checks the rest (a role's or a bank's account, a group beside receivables or
 * suppliers) and answers `INV_ITEM_ACCOUNT_NOT_ALLOWED`; the one already named stays offered even if it no longer fits, so a form
 * can show what is stored.
 */
export function accountOptions(accounts: readonly AccountResponse[], family: string, keep: string | null = null): ComboOption[] {
  return accounts
    .filter((account) => account.id === keep || (account.role === 'POSTING' && account.status === 'ACTIVE' && account.family === family))
    .map((account) => ({ value: account.id, code: account.code, label: account.name }));
}

/** The node's own reference fields as ids, for comparing a form with what is stored. */
export function ownIds(node: CatalogueNode): Record<AccountField | 'businessLineId', string | null> {
  return {
    inventoryAccountId: node.inventoryAccount?.id ?? null,
    salesAccountId: node.salesAccount?.id ?? null,
    costAccountId: node.costAccount?.id ?? null,
    businessLineId: node.businessLine?.id ?? null
  };
}

/** T-PRICE stage 4 (R-21 b): a node's sales accounts per branch as branch id to account id. */
export function branchAccountIds(node: CatalogueNode | null): Record<string, string> {
  const ids: Record<string, string> = {};
  for (const row of node?.branchSalesAccounts ?? []) ids[row.branch.id] = row.salesAccount.id;
  return ids;
}

/** Whether two branch-to-account maps name the same accounts for the same branches. */
export function sameBranchAccounts(a: Record<string, string>, b: Record<string, string>): boolean {
  const keys = Object.keys(a);
  return keys.length === Object.keys(b).length && keys.every((key) => a[key] === b[key]);
}
