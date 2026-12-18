import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { firstValueFrom } from 'rxjs';
import { BUDGET_FAMILIES, cellKey } from './budget-rules';
import { cellText } from './budget-segment-rules';

const PAGE = 200;

/** A named thing the budget answers by id: an account (code and name) or a dimension value. */
export interface Named {
  readonly code: string;
  readonly name: string;
}

/**
 * What the answers of UC-REP-044 and UC-REP-046 leave out: they carry the ids of accounts, cost centres and business lines, never
 * their codes and names. Read once by the page that shows them; a person who cannot read the chart or the dimensions gets the
 * start of the id instead ([Lookups.cell]).
 */
export class Lookups {
  constructor(
    readonly accounts: ReadonlyMap<string, Named>,
    readonly costCenters: ReadonlyMap<string, Named>,
    readonly businessLines: ReadonlyMap<string, Named>
  ) {}

  static readonly EMPTY = new Lookups(new Map(), new Map(), new Map());

  account(id: string): string {
    const found = this.accounts.get(id);
    return found ? `${found.code} ${found.name}` : id.slice(0, 8);
  }

  /** A dimension value as `code · name`, null being "Sin asignar" (the caller's word). */
  dimension(kind: 'cost' | 'line', id: string | null | undefined, unassigned: string): string {
    if (!id) return unassigned;
    const found = (kind === 'cost' ? this.costCenters : this.businessLines).get(id);
    return found ? found.code : id.slice(0, 8);
  }

  /** A cell as one text: the account and its two dimensions (BR-REP-014). */
  cell(accountId: string, costCenterId: string | null | undefined, businessLineId: string | null | undefined, unassigned: string): string {
    const found = this.accounts.get(accountId) ?? { code: accountId.slice(0, 8), name: '' };
    return cellText(
      found,
      costCenterId ? { code: this.dimension('cost', costCenterId, unassigned) } : null,
      businessLineId ? { code: this.dimension('line', businessLineId, unassigned) } : null,
      unassigned
    );
  }

  /** The key of a cell, for a lookup by cell. */
  static key = cellKey;
}

/** The permissions the lookups read with: the chart and the dimension values. */
export interface LookupAccess {
  readonly accounts: boolean;
  readonly dimensions: boolean;
}

/** Reads the accounts of the six budget families and the cost centres and business lines, as far as the person may. */
export async function loadLookups(coa: CoaApi, dim: DimApi, access: LookupAccess): Promise<Lookups> {
  const accounts = new Map<string, Named>();
  const values = async (kind: 'cost-centers' | 'business-lines'): Promise<Map<string, Named>> => {
    const found = new Map<string, Named>();
    if (!access.dimensions) return found;
    try {
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(dim.listDimensionValues({ path: { kind }, query: { page, size: PAGE } }));
        for (const item of answer.items) found.set(item.id, { code: item.code, name: item.name });
        if (!answer.page.hasNext) break;
      }
    } catch {
      // The names are a courtesy: without them the answer shows ids.
    }
    return found;
  };
  const chart = async (): Promise<void> => {
    if (!access.accounts) return;
    try {
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(coa.listAccounts({ query: { family: [...BUDGET_FAMILIES], page, size: PAGE } }));
        for (const item of answer.items) accounts.set(item.id, { code: item.code, name: item.name });
        if (!answer.page.hasNext) break;
      }
    } catch {
      // As above.
    }
  };
  const [centers, lines] = await Promise.all([values('cost-centers'), values('business-lines'), chart()]);
  return new Lookups(accounts, centers, lines);
}
