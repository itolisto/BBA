import type { DimensionValueResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import type { ComboOption } from '@bba/ui';
import { firstValueFrom } from 'rxjs';

/** The four kinds a journal line carries (ADR-0015), as the API names them. */
export type LineDimension = 'branches' | 'cost-centers' | 'business-lines' | 'projects';

/** The active values of each kind, for the pickers of the entry screen, the account card and the bank movement (UC-DIM-001 A3). */
export type DimensionOptions = Readonly<Record<LineDimension, readonly ComboOption[]>>;

const KINDS: readonly LineDimension[] = ['branches', 'cost-centers', 'business-lines', 'projects'];
const PAGE_SIZE = 200;

async function activeValues(api: DimApi, kind: LineDimension): Promise<DimensionValueResponse[]> {
  const values: DimensionValueResponse[] = [];
  for (let page = 1; ; page++) {
    const answer = await firstValueFrom(api.listDimensionValues({ path: { kind }, query: { active: true, page, size: PAGE_SIZE } }));
    values.push(...answer.items);
    if (!answer.page.hasNext) return values;
  }
}

/** Every kind's active values as picker options, code first, in code order. */
export async function loadDimensionOptions(api: DimApi): Promise<DimensionOptions> {
  const lists = await Promise.all(KINDS.map((kind) => activeValues(api, kind)));
  return Object.fromEntries(
    KINDS.map((kind, index) => [kind, lists[index].map((value) => ({ value: value.id, code: value.code, label: value.name }))])
  ) as unknown as DimensionOptions;
}

export const NO_DIMENSIONS: DimensionOptions = { branches: [], 'cost-centers': [], 'business-lines': [], projects: [] };
