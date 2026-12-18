import type { AccountResponse } from '@bba/api';
import type { CoaApi } from '@bba/api/coa';
import type { TreApi } from '@bba/api/tre';
import type { ComboOption } from '@bba/ui';
import { firstValueFrom } from 'rxjs';
import { type RoleAccount, lineAccountOptions } from './invoice-draft';

const PAGE_SIZE = 200;

/** The accounts a purchase line may name, with what the invoice form's pickers and its preview read (BR-PAY-009, BR-PUR-026). */
export interface LineAccounts {
  /** Active posting accounts a `GASTO` or `ACTIVO_FIJO` line may name; the API checks the rest (an asset line's must be a class's). */
  readonly options: ComboOption[];
  readonly accounts: ReadonlyMap<string, RoleAccount>;
  readonly roles: ReadonlyMap<string, RoleAccount>;
}

/** Every account of the chart, page by page (`account.read`). */
export async function loadAllAccounts(coa: CoaApi): Promise<AccountResponse[]> {
  const items: AccountResponse[] = [];
  for (let page = 1; ; page++) {
    const answer = await firstValueFrom(coa.listAccounts({ query: { page, size: PAGE_SIZE } }));
    items.push(...answer.items);
    if (!answer.page.hasNext) return items;
  }
}

/** The bank accounts' ledger accounts, for who may list them (`bank.read`); the API refuses the others by name (BR-PAY-009). */
export async function loadBankLedgerIds(treasury: TreApi, canBank: boolean): Promise<Set<string>> {
  const ids = new Set<string>();
  if (!canBank) return ids;
  try {
    for (let page = 1; ; page++) {
      const answer = await firstValueFrom(treasury.listBankAccounts({ query: { page, size: PAGE_SIZE } }));
      for (const bank of answer.items) ids.add(bank.ledgerAccount.id);
      if (!answer.page.hasNext) return ids;
    }
  } catch {
    return ids;
  }
}

/** The pickers' accounts for an order or invoice line (the invoice form's own test, `lineAccountOptions`). */
export async function loadLineAccounts(coa: CoaApi, treasury: TreApi, canBank: boolean): Promise<LineAccounts> {
  const [accounts, roles, bankLedger] = await Promise.all([
    loadAllAccounts(coa),
    firstValueFrom(coa.listSystemAccounts()),
    loadBankLedgerIds(treasury, canBank)
  ]);
  const roleAccounts = new Map<string, RoleAccount>();
  for (const item of roles.items) {
    if (item.account) roleAccounts.set(item.role, { id: item.account.id, code: item.account.code, name: item.account.name });
  }
  const subledger = new Set(['RECEIVABLES', 'SUPPLIERS', 'INVENTORY'].map((role) => roleAccounts.get(role)?.id ?? ''));
  return {
    options: lineAccountOptions(accounts, new Set([...roleAccounts.values()].map((account) => account.id)), subledger, bankLedger),
    accounts: new Map(accounts.map((account) => [account.id, { id: account.id, code: account.code, name: account.name }])),
    roles: roleAccounts
  };
}
