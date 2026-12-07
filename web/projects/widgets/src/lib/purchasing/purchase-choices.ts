import type { BranchRef, ProductResponse, SupplierResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { SupApi } from '@bba/api/sup';
import type { ComboOption } from '@bba/ui';
import { firstValueFrom } from 'rxjs';

/** The largest page the offset lists answer (`PAGE_SIZE_INVALID` above it). */
const PAGE_SIZE = 200;

type SupplierStatus = SupplierResponse['status'];

/**
 * The company's suppliers through UC-SUP-001 (`supplier.read`), every page: the active ones for a new order (BR-PUR-007), all of
 * them for the list's filter (an order keeps a supplier that was stopped since).
 */
export async function loadSuppliers(api: SupApi, status?: SupplierStatus): Promise<SupplierResponse[]> {
  const suppliers: SupplierResponse[] = [];
  for (let page = 1; ; page++) {
    const answer = await firstValueFrom(
      api.listSuppliers({ query: { page, size: PAGE_SIZE, sort: 'legalName', ...(status ? { status: [status] } : {}) } })
    );
    suppliers.push(...answer.items);
    if (!answer.page.hasNext) return suppliers;
  }
}

/** The active products of kind PRODUCTO through UC-INV-001 (`product.read`), for an inventory line (BR-PUR-006, BR-INV-003). */
export async function loadProducts(api: InvApi): Promise<ProductResponse[]> {
  const products: ProductResponse[] = [];
  for (let page = 1; ; page++) {
    const answer = await firstValueFrom(
      // BR-INV-017: only the goods available for purchase (the API refuses the others, UC-PUR-003 E6, UC-PAY-003 E19).
      api.listProducts({ query: { page, size: PAGE_SIZE, kind: ['PRODUCTO'], active: true, purchasable: true, sort: 'code' } })
    );
    products.push(...answer.items);
    if (!answer.page.hasNext) return products;
  }
}

/**
 * The company's branches from the stock answer (UC-INV-006, `stock.read`), as the transfer dialog takes them: a buyer holds no
 * `dimension.read` (UseCase-PUR.md, "The choices of the order's page"). Every active branch, and an inactive one that holds stock.
 */
export async function loadBranches(api: InvApi): Promise<BranchRef[]> {
  return (await firstValueFrom(api.getStock({ query: { size: 1 } }))).branches;
}

/** BR-PUR-008: a purchase line's presentation and the base units one holds (its factor). */
export interface Pack {
  readonly presentation: string;
  readonly factor: number;
}

/** The base unit: what a line in units, or of no product, is in. */
export const BASE_PACK: Pack = { presentation: 'UNIDAD', factor: 1 };

/** Each product's purchase presentation, on its card (BR-INV-016), by id. */
export function packsOf(products: readonly ProductResponse[]): Map<string, Pack> {
  return new Map(
    products.map((product) => [product.id, { presentation: product.purchasePresentation, factor: product.unitsPerPresentation }])
  );
}

/** The presentation a line takes when it is saved (BR-PUR-008): its card's, unless it is in the base unit or names no card. */
export function linePack(card: Pack | null | undefined, inBaseUnit: boolean): Pack {
  return !card || inBaseUnit ? BASE_PACK : card;
}

export function supplierOptions(suppliers: readonly SupplierResponse[]): ComboOption[] {
  return suppliers.map((supplier) => ({ value: supplier.id, code: supplier.code, label: supplier.legalName }));
}

export function branchOptions(branches: readonly BranchRef[]): ComboOption[] {
  return branches.map((branch) => ({ value: branch.id, code: branch.code, label: branch.name }));
}

export function productOptions(products: readonly ProductResponse[]): ComboOption[] {
  return products.map((product) => ({ value: product.id, code: product.code, label: `${product.name} (${product.unit})` }));
}

/**
 * Adds the option a saved draft names when the picker's list lacks it (a supplier, branch, cost centre or product made inactive
 * since): the field keeps showing it, and the API names it when the draft is saved or submitted (UC-PUR-005 E5).
 */
export function withSaved(options: readonly ComboOption[], saved: ComboOption | null): ComboOption[] {
  if (!saved || options.some((option) => option.value === saved.value)) return [...options];
  return [...options, saved];
}
