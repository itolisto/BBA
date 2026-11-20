import type { AccountResponse } from '@bba/api';
import type { TreeRow } from '@bba/ui';

export type Account = AccountResponse;
export type Family = AccountResponse['family'];

/** The six families in digit order (BR-COA-005). */
export const FAMILIES: readonly Family[] = ['ASSET', 'LIABILITY', 'EQUITY', 'INCOME', 'COST', 'EXPENSE'];

/** One row of the chart tree as the screen shows it (UC-COA-002 step 6). */
export interface AccountRow extends TreeRow {
  readonly account: Account;
  /** Direct sub-accounts, shown as "N sub." on a grouping account. */
  readonly childCount: number;
}

/** The accounts of one drawer, indexed for the tree. Built once per load; the screen never asks the API again to browse it. */
export interface ChartTree {
  readonly roots: readonly Account[];
  readonly children: ReadonlyMap<string, readonly Account[]>;
  readonly byId: ReadonlyMap<string, Account>;
}

/**
 * Builds the tree from `parentId` (UC-COA-002 step 5). The API answers in code order, and in that order a parent comes before its
 * sub-accounts, so children keep the order they arrive in. An account whose parent is not in the list is a root of this drawer.
 */
export function buildTree(accounts: readonly Account[]): ChartTree {
  const byId = new Map(accounts.map((account) => [account.id, account]));
  const children = new Map<string, Account[]>();
  const roots: Account[] = [];
  for (const account of accounts) {
    const parent = account.parentId ? byId.get(account.parentId) : undefined;
    if (!parent) {
      roots.push(account);
      continue;
    }
    const siblings = children.get(parent.id) ?? [];
    siblings.push(account);
    children.set(parent.id, siblings);
  }
  return { roots, children, byId };
}

/** Lower case without accents, so "CAJA", "caja" and "cája" are the same search (UC-COA-002 A3). */
export function normalise(text: string): string {
  return text
    .normalize('NFD')
    .replace(/\p{Diacritic}/gu, '')
    .toLowerCase()
    .trim();
}

/** The ids from the root down to the account's parent. */
export function ancestorsOf(tree: ChartTree, id: string): string[] {
  const path: string[] = [];
  let current = tree.byId.get(id);
  while (current?.parentId && tree.byId.has(current.parentId)) {
    path.unshift(current.parentId);
    current = tree.byId.get(current.parentId);
  }
  return path;
}

/** The first posting account in code order: the one selected when a drawer opens (UC-COA-002 step 5). */
export function firstPosting(tree: ChartTree): Account | null {
  const walk = (accounts: readonly Account[]): Account | null => {
    for (const account of accounts) {
      if (account.role === 'POSTING') return account;
      const found = walk(tree.children.get(account.id) ?? []);
      if (found) return found;
    }
    return null;
  };
  return walk(tree.roots);
}

/** Every grouping account: "Desplegar todo" (UC-COA-002 A4). */
export function allExpandable(tree: ChartTree): Set<string> {
  return new Set([...tree.children.keys()]);
}

/**
 * The rows to show, in order. Without a search: the roots and the sub-accounts of every expanded account. With a search: the
 * accounts whose code or name contains the text (ignoring case and accents), with their ancestors, all expanded (UC-COA-002 A3).
 */
export function visibleRows(tree: ChartTree, expanded: ReadonlySet<string>, search: string): AccountRow[] {
  const query = normalise(search);
  let keep: Set<string> | null = null;
  if (query) {
    keep = new Set<string>();
    for (const account of tree.byId.values()) {
      if (account.code.includes(query) || normalise(account.name).includes(query)) {
        keep.add(account.id);
        for (const ancestor of ancestorsOf(tree, account.id)) keep.add(ancestor);
      }
    }
  }
  const rows: AccountRow[] = [];
  const walk = (accounts: readonly Account[], level: number): void => {
    for (const account of accounts) {
      if (keep && !keep.has(account.id)) continue;
      const children = tree.children.get(account.id) ?? [];
      const shownChildren = keep ? children.filter((child) => keep.has(child.id)) : children;
      const isExpanded = keep ? shownChildren.length > 0 : expanded.has(account.id);
      rows.push({
        id: account.id,
        level,
        expandable: shownChildren.length > 0,
        expanded: isExpanded,
        account,
        childCount: children.length
      });
      if (isExpanded) walk(shownChildren, level + 1);
    }
  };
  walk(tree.roots, 1);
  return rows;
}

/** "Auto" on a posting account that requires a dimension or names a default one (UC-COA-002 step 6, BR-DIM-002). */
export const isAutomatic = (account: Account): boolean =>
  account.role === 'POSTING' &&
  (account.requireCostCenter ||
    account.requireBusinessLine ||
    account.requireProject ||
    !!account.defaultCostCenter ||
    !!account.defaultBusinessLine ||
    !!account.defaultProject);

/** Families whose balance is on the debit side: assets, costs and expenses (the prototype's sign, `sumAccount41` L11467). */
const DEBIT_FAMILIES: ReadonlySet<Family> = new Set<Family>(['ASSET', 'COST', 'EXPENSE']);

/**
 * The balance of [account] from the closing balances of the posting accounts ([net]: code to debit less credit): the account's own,
 * or for a grouping account the sum of every posting account under it (a sub-account's code starts with its parent's, BR-COA-005).
 */
export function netBalance(account: Account, net: ReadonlyMap<string, number>): number {
  if (account.role === 'POSTING') return net.get(account.code) ?? 0;
  let sum = 0;
  for (const [code, value] of net) if (code.startsWith(account.code)) sum += value;
  return sum;
}

/**
 * The journal lines of [account] (UC-COA-003 step 4, "Movimientos registrados"): its own, or for a grouping account, which has none,
 * the total of the accounts of [tree] whose code starts with its code.
 */
export function lineCountOf(account: Account, tree: ChartTree): number {
  if (account.role === 'POSTING') return account.lineCount;
  let sum = 0;
  for (const other of tree.byId.values()) if (other.code.startsWith(account.code)) sum += other.lineCount;
  return sum;
}

/** The code lengths of the six levels (BR-COA-001). */
const LENGTHS = [1, 2, 3, 5, 7, 9];

/** The code length of a sub-account of [code], or null when [code] is at level 6 and can have none (BR-COA-006). */
export function childLength(code: string): number | null {
  const index = LENGTHS.indexOf(code.length);
  return index < 0 || index === LENGTHS.length - 1 ? null : LENGTHS[index + 1];
}

/**
 * The code proposed for a new sub-account of [parent] (UC-COA-005 step 2): the parent's code followed by the largest suffix among
 * its sub-accounts of the next level plus one, padded; when that does not fit, or is the beginning of another account's code, the
 * first free one. Null when no code is left. [tree] is the parent's drawer, which holds every account whose code begins with its.
 */
export function proposeCode(parent: Account, tree: ChartTree): string | null {
  const length = childLength(parent.code);
  if (length === null) return null;
  const digits = length - parent.code.length;
  const codes = [...tree.byId.values()].map((account) => account.code);
  const free = (code: string): boolean => !codes.some((other) => other.startsWith(code));
  const code = (suffix: number): string => parent.code + String(suffix).padStart(digits, '0');
  const suffixes = codes
    .filter((other) => other.length === length && other.startsWith(parent.code))
    .map((other) => Number(other.slice(parent.code.length)));
  const largest = 10 ** digits - 1;
  const next = (suffixes.length > 0 ? Math.max(...suffixes) : 0) + 1;
  if (next <= largest && free(code(next))) return code(next);
  for (let suffix = 1; suffix <= largest; suffix++) if (free(code(suffix))) return code(suffix);
  return null;
}

/** [net] on the side the account's family keeps its balance: positive when it is there, negative on the other side. */
export function naturalBalance(account: Account, net: number): number {
  return DEBIT_FAMILIES.has(account.family) ? net : -net;
}
