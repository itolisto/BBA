import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import type { ComboOption } from '@bba/ui';
import { type DimensionOptions, NO_DIMENSIONS, branchOptions, loadBranches, loadDimensionOptions } from '@bba/widgets';
import { firstValueFrom } from 'rxjs';

const PAGE_SIZE = 200;

/**
 * The active posting accounts, for who may read the chart (`account.read`): the pickers of the regularisation note and of an expense
 * report's receipts (BR-PAY-043). The API refuses the ones a note cannot use (`PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED`).
 */
export async function loadPostingAccountChoices(coa: CoaApi): Promise<ComboOption[]> {
  const options: ComboOption[] = [];
  for (let page = 1; ; page++) {
    const answer = await firstValueFrom(coa.listAccounts({ query: { page, size: PAGE_SIZE } }));
    for (const account of answer.items) {
      if (account.role === 'POSTING' && account.status === 'ACTIVE') {
        options.push({ value: account.id, code: account.code, label: account.name });
      }
    }
    if (!answer.page.hasNext) return options;
  }
}

/** The branches and the other dimensions a note or a receipt may carry: branches from the stock for who reads it, else the dimensions. */
export interface DimensionChoices {
  readonly branches: ComboOption[];
  readonly costCenters: ComboOption[];
  readonly businessLines: ComboOption[];
  readonly projects: ComboOption[];
}

export async function loadDimensionChoices(
  inventory: InvApi,
  dimensions: DimApi,
  can: (permission: string) => boolean
): Promise<DimensionChoices> {
  const [branches, values] = await Promise.all([
    can('stock.read') ? loadBranches(inventory) : Promise.resolve(null),
    can('dimension.read') ? loadDimensionOptions(dimensions) : Promise.resolve<DimensionOptions>(NO_DIMENSIONS)
  ]);
  return {
    branches: branches ? branchOptions(branches.filter((branch) => branch.active)) : [...values.branches],
    costCenters: [...values['cost-centers']],
    businessLines: [...values['business-lines']],
    projects: [...values.projects]
  };
}
