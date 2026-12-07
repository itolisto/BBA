import type { AccountResponse, ItemClassResponse } from '@bba/api';
import { CoaApi } from '@bba/api/coa';
import { DimApi } from '@bba/api/dim';
import { InvApi } from '@bba/api/inv';
import type { ComboOption } from '@bba/ui';
import { firstValueFrom } from 'rxjs';

const PAGE_SIZE = 200;

/** Every page of a paged list, in order. */
async function allPages<T>(read: (page: number) => Promise<{ items: T[]; page: { hasNext: boolean } }>): Promise<T[]> {
  const items: T[] = [];
  for (let page = 1; ; page++) {
    const answer = await read(page);
    items.push(...answer.items);
    if (!answer.page.hasNext) return items;
  }
}

/** The whole catalogue, in `path` order (UC-INV-012: a catalogue has tens to a few hundred nodes, 200 at a time). */
export function loadCatalogue(api: InvApi): Promise<ItemClassResponse[]> {
  return allPages((page) => firstValueFrom(api.listItemClasses({ query: { page, size: PAGE_SIZE } })));
}

/** The chart of accounts, for the account pickers of a node or an item (`account.read`). */
export function loadAccounts(api: CoaApi): Promise<AccountResponse[]> {
  return allPages((page) => firstValueFrom(api.listAccounts({ query: { page, size: PAGE_SIZE } })));
}

/**
 * The business lines a node or an item may name (`dimension.read`): the active ones, and the one already named even if it is no
 * longer active, so a form can show what is stored.
 */
export async function loadBusinessLines(api: DimApi, keep: { id: string; code: string; name: string } | null): Promise<ComboOption[]> {
  const values = await allPages((page) =>
    firstValueFrom(api.listDimensionValues({ path: { kind: 'business-lines' }, query: { active: true, page, size: PAGE_SIZE } }))
  );
  const options = values.map((value) => ({ value: value.id, code: value.code, label: value.name }));
  if (keep && !options.some((option) => option.value === keep.id)) options.push({ value: keep.id, code: keep.code, label: keep.name });
  return options;
}
