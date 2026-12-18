import { type Locator, type Page, expect } from '@playwright/test';
import { accountByCode, headers } from './api';
import { productByCode } from './inventory';

/** Purchase order fields the specs read. */
export interface OrderJson {
  id: string;
  number: string;
  status:
    | 'BORRADOR'
    | 'PENDIENTE_REVISION'
    | 'PENDIENTE_AUTORIZACION'
    | 'APROBADA'
    | 'RECHAZADA'
    | 'CANCELADA'
    | 'FACTURADA_PARCIAL'
    | 'FACTURADA';
  approvalLevel: number;
  total: number;
  version: number;
  round?: { stepCount: number } | null;
  /** Its pending revision's number, and its revisions (BR-PUR-010, slice 12c). */
  pendingRevision?: number | null;
  revisions?: { number: number; version: number; status: string }[];
}

/** The first company's seeded active supplier (db/seeds/080) and branch (060) the specs order from. */
export const SUPPLIER = 'Distribuidora La Económica, S.A.';
export const BRANCH = 'ASTRA Zona 12';
export const BRANCH_CODE = '0101';
export const PRODUCT_CODE = 'AB-001';

/**
 * The accounts an order's non-inventory lines name since V270 T-BUD B3 (BR-PUR-026): "Papelería y útiles" for a `GASTO` line, no
 * dimension required, and the computers' asset account for an `ACTIVO_FIJO` line (a class account, BR-AST-007).
 */
export const EXPENSE_LINE_ACCOUNT = '612010109';
export const ASSET_LINE_ACCOUNT = '121010103';

/** The ids of those two accounts, read with [page]'s cookies (the purchasing assistant holds `account.read`). */
export interface LineAccounts {
  readonly expense: string;
  readonly asset: string;
}

export async function lineAccounts(page: Page): Promise<LineAccounts> {
  const expense = await accountByCode(page, EXPENSE_LINE_ACCOUNT, 'EXPENSE');
  const asset = await accountByCode(page, ASSET_LINE_ACCOUNT, 'ASSET');
  return { expense: expense.id, asset: asset.id };
}

/** The lines of each approval level (BR-PUR-001), prices with IVA in cents, quantities in thousandths. */
export const LEVEL_LINES = {
  /** Q450.00: 10 bottles at Q45.00. */
  1: (productId: string) => [{ kind: 'INVENTARIO', productId, quantity: 10_000, unitPrice: 4_500 }],
  /** Q6,900.00 (the use case's sample): 12 at Q450.00 and a service of Q1,500.00. */
  2: (productId: string, accounts: LineAccounts) => [
    { kind: 'INVENTARIO', productId, quantity: 12_000, unitPrice: 45_000 },
    { kind: 'GASTO', description: 'Servicio de fumigación de bodega', accountId: accounts.expense, quantity: 1_000, unitPrice: 150_000 }
  ],
  /** Q30,000.00: one fixed asset. */
  3: (_productId: string, accounts: LineAccounts) => [
    { kind: 'ACTIVO_FIJO', description: 'Planta eléctrica de respaldo', accountId: accounts.asset, quantity: 1_000, unitPrice: 3_000_000 }
  ]
} as const;

/** Today in Guatemala as `YYYY-MM-DD` (UTC-6, no daylight saving), the day the API checks an order date against. */
export const todayGT = (): string => new Date(Date.now() - 6 * 3600 * 1000).toISOString().slice(0, 10);

/** The id of the seeded active supplier, through UC-SUP-001 with the page's cookies. */
export async function supplierId(page: Page): Promise<string> {
  const answer = await page.request.get(`/api/v1/suppliers?status=ACTIVO&size=200`);
  const found = ((await answer.json()) as { items: { id: string; legalName: string }[] }).items.find((item) => item.legalName === SUPPLIER);
  if (!found) throw new Error(`supplier ${SUPPLIER} not found`);
  return found.id;
}

/** The id of a branch from the stock answer (UC-INV-006), as the order's page takes it. */
export async function branchId(page: Page, code = BRANCH_CODE): Promise<string> {
  const answer = await page.request.get('/api/v1/stock?size=1');
  const found = ((await answer.json()) as { branches: { id: string; code: string }[] }).branches.find((item) => item.code === code);
  if (!found) throw new Error(`branch ${code} not found`);
  return found.id;
}

/** Creates a draft of [level] as [page]'s user (the purchasing assistant), with a quote reference unless told otherwise. */
export async function createOrder(page: Page, level: 1 | 2 | 3, quoteReference: string | null = 'COT-E2E'): Promise<OrderJson> {
  const product = await productByCode(page, PRODUCT_CODE);
  const answer = await page.request.post('/api/v1/purchase-orders', {
    data: {
      orderDate: todayGT(),
      requiredDate: todayGT(),
      supplierId: await supplierId(page),
      branchId: await branchId(page),
      ...(quoteReference ? { quoteReference } : {}),
      notes: 'Orden de prueba e2e',
      lines: LEVEL_LINES[level](product.id, level === 1 ? { expense: '', asset: '' } : await lineAccounts(page))
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`creating an order answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as OrderJson;
}

export async function orderOf(page: Page, id: string): Promise<OrderJson> {
  return (await (await page.request.get(`/api/v1/purchase-orders/${id}`)).json()) as OrderJson;
}

/** Runs an action (`submit`, `review`, `approve`, `reject`, `cancel`) with the order's current version as `If-Match`. */
export async function act(page: Page, id: string, action: string, body?: Record<string, unknown>): Promise<OrderJson> {
  const current = await orderOf(page, id);
  const answer = await page.request.post(`/api/v1/purchase-orders/${id}/${action}`, {
    ...(body ? { data: body } : {}),
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as OrderJson;
}

/** The people of an order's approval, each signed in on a page of their own. */
export interface People {
  readonly purchasing: Page;
  readonly reviewer: Page;
  readonly logistics: Page;
  readonly admin: Page;
}

/**
 * Leaves an order in a terminal state, since orders are never deleted (UseCase-PUR.md): the creator cancels a draft, the reviewer
 * rejects one pending review (the logistics manager a level-2 one, whose single step is the authorisation's, R3), the logistics
 * manager (management at level 3) rejects one pending authorisation, and the reviewer cancels an approved one. A rejected or
 * cancelled order is left as it is.
 */
export async function finish(people: Partial<People>, id: string | null): Promise<void> {
  if (!id) return;
  const reader = people.purchasing ?? people.reviewer ?? people.logistics ?? people.admin;
  if (!reader) return;
  const order = await orderOf(reader, id);
  const reason = { reason: 'Limpieza de la prueba e2e' };
  switch (order.status) {
    case 'BORRADOR':
      if (people.purchasing) await act(people.purchasing, id, 'cancel', reason);
      break;
    case 'PENDIENTE_REVISION': {
      const page = order.approvalLevel === 2 && order.round?.stepCount === 1 ? people.logistics : people.reviewer;
      if (page) await act(page, id, 'reject', reason);
      break;
    }
    case 'PENDIENTE_AUTORIZACION': {
      const page = order.approvalLevel === 3 ? people.admin : people.logistics;
      if (page) await act(page, id, 'reject', reason);
      break;
    }
    case 'APROBADA':
      if (people.reviewer) await act(people.reviewer, id, 'cancel', reason);
      break;
    default:
      break;
  }
}

/** Picks an option of a `bba-combobox` by its label and the option's visible text. */
export async function pick(page: Page, scope: Locator | Page, label: string, option: string): Promise<void> {
  await scope.getByRole('combobox', { name: label }).click();
  await scope.getByRole('combobox', { name: label }).fill(option);
  await page
    .getByRole('option', { name: new RegExp(option.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')) })
    .first()
    .click();
}

/** Confirms the open confirmation dialog with [button], after writing [reason] when it asks for one. */
export async function confirmDialog(page: Page, button: string, reason?: string): Promise<void> {
  const dialog = page.getByRole('dialog');
  if (reason) await dialog.getByRole('textbox').fill(reason);
  await dialog.getByRole('button', { name: button, exact: true }).click();
  await expect(dialog).toHaveCount(0);
}
