import type { AccountResponse, BankAccountResponse, CustomerResponse, ProductResponse } from '@bba/api';
import { CliApi } from '@bba/api/cli';
import { CoaApi } from '@bba/api/coa';
import { InvApi } from '@bba/api/inv';
import { TreApi } from '@bba/api/tre';
import { firstValueFrom } from 'rxjs';

/** The largest page the offset lists answer (`PAGE_SIZE_INVALID` above it). */
const PAGE_SIZE = 200;

type CustomerStatus = CustomerResponse['status'];

/** Reads every page of an offset list. */
async function allPages<T>(read: (page: number) => Promise<{ items: T[]; page: { hasNext: boolean } }>): Promise<T[]> {
  const items: T[] = [];
  for (let page = 1; ; page++) {
    const answer = await read(page);
    items.push(...answer.items);
    if (!answer.page.hasNext) return items;
  }
}

/**
 * The company's customers through UC-CLI-001 (`customer.read`), every page by name: the ACTIVO ones (the consumer final among
 * them) for a new sale (BR-CLI-001, BR-CLI-007), all of them for the list's filter (a sale keeps a customer stopped since).
 */
export function loadCustomers(api: CliApi, status?: CustomerStatus): Promise<CustomerResponse[]> {
  return allPages((page) =>
    firstValueFrom(api.listCustomers({ query: { page, size: PAGE_SIZE, sort: 'legalName', ...(status ? { status: [status] } : {}) } }))
  );
}

/**
 * The active products of both kinds available for sale through UC-INV-001 (`product.read`), by code: a sale sells goods and
 * services (BR-INV-010), only those for sale (BR-INV-017; the API refuses the others, UC-SAL-003 E20).
 */
export function loadProducts(api: InvApi): Promise<ProductResponse[]> {
  return allPages((page) =>
    firstValueFrom(api.listProducts({ query: { page, size: PAGE_SIZE, active: true, sellable: true, sort: 'code' } }))
  );
}

/** The active bank accounts in GTQ through UC-TRE-001, for a cash sale received on one (only for `bank.read`, UC-SAL-003 E17). */
export async function loadBankAccounts(api: TreApi): Promise<BankAccountResponse[]> {
  const accounts = await allPages((page) => firstValueFrom(api.listBankAccounts({ query: { page, size: PAGE_SIZE, active: true } })));
  return accounts.filter((account) => account.active && account.currency === 'GTQ');
}

/** The chart's accounts through UC-COA-001 (`account.read`), for the preview's names and the dimensions each requires. */
export function loadAccounts(api: CoaApi): Promise<AccountResponse[]> {
  return allPages((page) => firstValueFrom(api.listAccounts({ query: { page, size: PAGE_SIZE } })));
}
