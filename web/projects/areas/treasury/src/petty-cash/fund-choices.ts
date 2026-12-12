import { AuthApi } from '@bba/api/auth';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import type { ComboOption } from '@bba/ui';
import { branchOptions, loadBranches, loadDimensionOptions } from '@bba/widgets';
import { firstValueFrom } from 'rxjs';

const PAGE_SIZE = 200;

/** BR-TRE-019: the accounts a fund may hold are active posting accounts under 111, the cash; the API refuses any a role or a bank holds. */
export async function loadCashAccountChoices(coa: CoaApi): Promise<ComboOption[]> {
  const options: ComboOption[] = [];
  for (let page = 1; ; page++) {
    const answer = await firstValueFrom(coa.listAccounts({ query: { family: ['ASSET'], page, size: PAGE_SIZE } }));
    for (const account of answer.items) {
      if (account.role === 'POSTING' && account.status === 'ACTIVE' && account.code.startsWith('111')) {
        options.push({ value: account.id, code: account.code, label: account.name });
      }
    }
    if (!answer.page.hasNext) return options;
  }
}

/** The active branches, from the stock for who reads it, else from the dimensions. */
export async function loadBranchChoices(
  inventory: InvApi,
  dimensions: DimApi,
  can: (permission: string) => boolean
): Promise<ComboOption[]> {
  if (can('stock.read')) return branchOptions((await loadBranches(inventory)).filter((branch) => branch.active));
  if (can('dimension.read')) return [...(await loadDimensionOptions(dimensions)).branches];
  return [];
}

/** The active users, who may keep a fund (UC-TRE-034): read with `user.read`. */
export async function loadUserChoices(auth: AuthApi): Promise<ComboOption[]> {
  const options: ComboOption[] = [];
  for (let page = 1; ; page++) {
    const answer = await firstValueFrom(auth.listUsers({ query: { page, size: PAGE_SIZE } }));
    for (const user of answer.items) {
      if (user.status === 'ACTIVE') options.push({ value: user.id, code: user.email, label: user.name });
    }
    if (!answer.page.hasNext) return options;
  }
}
