import type { AccountLookupResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { firstValueFrom } from 'rxjs';

/**
 * The form pickers' reads of the chart (UC-COA-010, BR-AUTH-017): active posting accounts by system role, by id or by purpose, through
 * `GET /account-lookup`, which a holder of `account.lookup` alone may ask only so (a bare list is refused). A repeated parameter is an OR
 * and different parameters an AND, so roles and ids are always separate requests. A refusal is thrown, never swallowed: the screen's
 * error state shows it.
 */
const PAGE_SIZE = 200;
/** The most ids one request may carry (UC-COA-010 E3). */
export const LOOKUP_MAX_IDS = 100;

/** Whether the session may use the account lookup: its code or the chart's read code (BR-AUTH-017). */
export function canLookUpAccounts(can: (permission: string) => boolean): boolean {
  return can('account.lookup') || can('account.read');
}

/** Whether the session may use the dimension lookup: its code or the dimension screen's read code (BR-AUTH-017). */
export function canLookUpDimensions(can: (permission: string) => boolean): boolean {
  return can('dimension.lookup') || can('dimension.read');
}

async function pages(
  api: CoaApi,
  query: { systemRole?: string[]; id?: string[]; purpose?: 'CONSUMPTION' }
): Promise<AccountLookupResponse[]> {
  const items: AccountLookupResponse[] = [];
  for (let page = 1; ; page++) {
    const answer = await firstValueFrom(api.lookupAccounts({ query: { ...query, page, size: PAGE_SIZE } }));
    items.push(...answer.items);
    if (!answer.page.hasNext) return items;
  }
}

/** The accounts that hold [roles] (BR-COA-007), one request; a role with no account has no item. */
export async function lookUpAccountsByRole(api: CoaApi, roles: readonly string[]): Promise<AccountLookupResponse[]> {
  const distinct = [...new Set(roles)];
  return distinct.length === 0 ? [] : pages(api, { systemRole: distinct });
}

/** The accounts among [ids] that are active posting accounts of the company, in requests of at most 100 ids. */
export async function lookUpAccountsById(api: CoaApi, ids: readonly string[]): Promise<AccountLookupResponse[]> {
  const distinct = [...new Set(ids)];
  const found: AccountLookupResponse[] = [];
  for (let from = 0; from < distinct.length; from += LOOKUP_MAX_IDS) {
    found.push(...(await pages(api, { id: distinct.slice(from, from + LOOKUP_MAX_IDS) })));
  }
  return found;
}

/** The accounts an internal-consumption adjustment may take (BR-INV-032), every page. */
export function lookUpConsumptionAccounts(api: CoaApi): Promise<AccountLookupResponse[]> {
  return pages(api, { purpose: 'CONSUMPTION' });
}

/** An account's system role, when it holds one (zero or one today). */
export function roleOf(account: AccountLookupResponse): string | null {
  return account.systemRoles[0] ?? null;
}
