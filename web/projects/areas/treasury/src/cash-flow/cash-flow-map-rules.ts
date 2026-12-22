import type { CashFlowMapRow, CashFlowRubroPatchRequest, CashFlowRubroResponse } from '@bba/api';
import type { TreeRow } from '@bba/ui';

export type Activity = CashFlowRubroResponse['activity'];
export const ACTIVITIES: readonly Activity[] = ['OPERACION', 'INVERSION', 'FINANCIAMIENTO'];

/** UC-TRE-028: 2 to 30 characters, `A-Z`, digits and `_`, starting with a letter. */
export const CODE_PATTERN = /^[A-Z][A-Z0-9_]{1,29}$/;
export const CODE_LENGTH = 30;
export const NAME_LENGTH = 80;

export const isRubroCode = (code: string): boolean => CODE_PATTERN.test(code);

/**
 * The code a name proposes (GAP-TREASURY-04): capitals without accents, every run of other characters one `_`, starting with a
 * letter and cut at 30. The person never has to invent it; it stays editable until the rubro is saved.
 */
export function rubroCodeFrom(name: string): string {
  const base = name
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toUpperCase()
    .replace(/[^A-Z0-9]+/g, '_')
    .replace(/^[^A-Z]+/, '')
    .replace(/_+$/, '');
  return base.slice(0, CODE_LENGTH).replace(/_+$/, '');
}

/** The form of a rubro, as the dialog holds it. */
export interface RubroForm {
  readonly name: string;
  readonly activity: Activity;
  readonly active: boolean;
}

/** UC-TRE-029: only what changed, so a body with nothing is "nothing to save" (A1). */
export function rubroChanges(current: CashFlowRubroResponse, form: RubroForm): CashFlowRubroPatchRequest {
  const body: { name?: string; activity?: Activity; active?: boolean } = {};
  const name = form.name.trim();
  if (name !== current.name) body.name = name;
  if (form.activity !== current.activity) body.activity = form.activity;
  if (form.active !== current.active) body.active = form.active;
  return body;
}

/** What the filter of the map keeps: every account, the ones that name a rubro of their own, or the cash with no rubro at all. */
export type MapFilter = 'all' | 'own' | 'sin-rubro';
export const MAP_FILTERS: readonly MapFilter[] = ['all', 'own', 'sin-rubro'];

export const mapFilterOf = (text: string | undefined): MapFilter =>
  (MAP_FILTERS as readonly string[]).includes(text ?? '') ? (text as MapFilter) : 'all';

/** A posting account the statement cannot classify: not cash, no rubro of its own nor an ancestor's (BR-FIN-014). */
export const isUnclassified = (row: CashFlowMapRow): boolean => row.role === 'POSTING' && !row.cash && !row.effective;

/** A row of the map's tree. */
export interface MapTreeRow extends TreeRow {
  readonly account: CashFlowMapRow;
  /** Direct sub-accounts, for "N sub." on a group. */
  readonly childCount: number;
}

export interface MapTree {
  readonly roots: readonly CashFlowMapRow[];
  readonly children: ReadonlyMap<string, readonly CashFlowMapRow[]>;
  readonly byId: ReadonlyMap<string, CashFlowMapRow>;
}

/** The tree from `parentId`; the API answers by code, so a parent comes before its sub-accounts. A row whose parent is not listed is a root. */
export function buildMapTree(rows: readonly CashFlowMapRow[]): MapTree {
  const byId = new Map(rows.map((row) => [row.accountId, row]));
  const children = new Map<string, CashFlowMapRow[]>();
  const roots: CashFlowMapRow[] = [];
  for (const row of rows) {
    const parent = row.parentId ? byId.get(row.parentId) : undefined;
    if (!parent) {
      roots.push(row);
      continue;
    }
    const siblings = children.get(parent.accountId) ?? [];
    siblings.push(row);
    children.set(parent.accountId, siblings);
  }
  return { roots, children, byId };
}

/** Lower case without accents: "CAJA", "caja" and "cája" are one search. */
export function normalise(text: string): string {
  return text
    .normalize('NFD')
    .replace(/\p{Diacritic}/gu, '')
    .toLowerCase()
    .trim();
}

function ancestorsOf(tree: MapTree, id: string): string[] {
  const path: string[] = [];
  let current = tree.byId.get(id);
  while (current?.parentId && tree.byId.has(current.parentId)) {
    path.unshift(current.parentId);
    current = tree.byId.get(current.parentId);
  }
  return path;
}

/** Every group: "Desplegar todo". */
export const allExpandable = (tree: MapTree): Set<string> => new Set(tree.children.keys());

const matchesFilter = (row: CashFlowMapRow, filter: MapFilter): boolean =>
  filter === 'all' ? true : filter === 'own' ? !!row.own : isUnclassified(row);

/**
 * The rows to show, in order. With neither a search nor a filter: the roots and the sub-accounts of every expanded group. With
 * either: the accounts that match, with their ancestors, all expanded.
 */
export function visibleMapRows(tree: MapTree, expanded: ReadonlySet<string>, search: string, filter: MapFilter): MapTreeRow[] {
  const query = normalise(search);
  let keep: Set<string> | null = null;
  if (query || filter !== 'all') {
    keep = new Set<string>();
    for (const row of tree.byId.values()) {
      const found = !query || row.code.includes(query) || normalise(row.name).includes(query);
      if (found && matchesFilter(row, filter)) {
        keep.add(row.accountId);
        for (const ancestor of ancestorsOf(tree, row.accountId)) keep.add(ancestor);
      }
    }
  }
  const rows: MapTreeRow[] = [];
  const walk = (accounts: readonly CashFlowMapRow[], level: number): void => {
    for (const account of accounts) {
      if (keep && !keep.has(account.accountId)) continue;
      const children = tree.children.get(account.accountId) ?? [];
      const shown = keep ? children.filter((child) => keep.has(child.accountId)) : children;
      const isExpanded = keep ? shown.length > 0 : expanded.has(account.accountId);
      rows.push({
        id: account.accountId,
        level,
        expandable: shown.length > 0,
        expanded: isExpanded,
        account,
        childCount: children.length
      });
      if (isExpanded) walk(shown, level + 1);
    }
  };
  walk(tree.roots, 1);
  return rows;
}

/** How many posting accounts the statement cannot classify (BR-FIN-014): the number the map warns with. */
export const unclassifiedCount = (rows: readonly CashFlowMapRow[]): number => rows.filter(isUnclassified).length;
