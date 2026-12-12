import type { SupplierResponse } from '@bba/api';
import type { DimApi } from '@bba/api/dim';
import type { InvApi } from '@bba/api/inv';
import type { SupApi } from '@bba/api/sup';
import type { SessionStore } from '@bba/core';
import type { ComboOption } from '@bba/ui';
import { branchOptions, loadBranches, loadDimensionOptions } from '@bba/widgets';
import { firstValueFrom } from 'rxjs';

/** The largest page the offset lists answer (`PAGE_SIZE_INVALID` above it). */
const PAGE_SIZE = 200;

/**
 * The company's suppliers from abroad (`origin=EXTERIOR`, UC-SUP-001), every page: the active ones for a new file (UC-PUR-022: the
 * supplier is from abroad and active), all of them for the list's filter (a file keeps a supplier stopped since).
 */
export async function loadForeignSuppliers(api: SupApi, activeOnly: boolean): Promise<SupplierResponse[]> {
  const suppliers: SupplierResponse[] = [];
  for (let page = 1; ; page++) {
    const answer = await firstValueFrom(
      api.listSuppliers({
        query: { page, size: PAGE_SIZE, sort: 'legalName', origin: 'EXTERIOR', ...(activeOnly ? { status: ['ACTIVO' as const] } : {}) }
      })
    );
    suppliers.push(...answer.items);
    if (!answer.page.hasNext) return suppliers;
  }
}

/** The active branches: from the stock for who reads it, else from the dimensions; none for who reads neither. */
export async function loadBranchChoices(session: SessionStore, inventory: InvApi, dimensions: DimApi): Promise<ComboOption[]> {
  if (session.can('stock.read')) return branchOptions((await loadBranches(inventory)).filter((branch) => branch.active));
  if (session.can('dimension.read')) return [...((await loadDimensionOptions(dimensions)).branches ?? [])];
  return [];
}
