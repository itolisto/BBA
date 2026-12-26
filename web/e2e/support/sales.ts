import { type Page, expect } from '@playwright/test';
import { headers, today } from './api';
import { branchId, productByCode } from './inventory';
import { USERS, password } from './session';
import { freeTerminal } from './terminals';

/** Sale fields the specs read. */
export interface SaleJson {
  id: string;
  number: string;
  version: number;
  status: 'EMITIDA' | 'ANULADA';
  felStatus: 'PENDIENTE' | 'CERTIFICADO' | 'RECHAZADO' | 'ANULACION_PENDIENTE' | 'ANULADO';
  total: number;
  base: number;
  vat: number;
  discount: number;
  balance: number;
  dueDate: string;
  customer: { id: string; legalName: string };
  receiver: { nit: string; name: string; idKind: string };
  fel: { uuid: string | null; series: string | null; number: string | null };
  entry: { id: string; number: string };
  costEntry: { id: string; number: string } | null;
  reversal: { id: string; number: string } | null;
  costReversal: { id: string; number: string } | null;
  lines?: { lineNo: number; amount: number; discount: number; base: number; vat: number }[];
  /** UC-SAL-004 E23: whether a void asks what happened to the goods, and what the void's request said. */
  voidReturnsGoods: boolean;
  goodsOutcome: 'RECIBIDA' | 'NO_SALIO' | null;
  goodsReference: string | null;
}

/**
 * What the sales specs sell, in the first demo company: the snacks AB-002 (120 units at 0101, Q5.00), which no inventory spec reads,
 * and the delivery service SV-001 (Q25.00), which moves no stock. Every sale is voided in `finally` by the finance manager, which
 * gives the stock, the customer's balance and the entries back (a sale is never deleted; its rows stay in the kardex and the journal).
 */
export const SALE_PRODUCT = 'AB-002';
export const SALE_SERVICE = 'SV-001';
export const SALE_BRANCH = '0101';
/** The seeded credit customer (limit Q50,000.00, 30 days). */
export const CREDIT_CUSTOMER = 'Corporación Hotelera del Lago, S.A.';
/**
 * The sales account (411010101) requires a cost centre and a business line (seeds README, BR-JRN-013), and the server fills none in
 * (BR-DIM-002): every sale names the ones the account suggests, "02 Ventas" and "05 Abarrotes".
 */
export const COST_CENTER = { code: '02', name: 'Ventas' };
export const BUSINESS_LINE = { code: '05', name: 'Abarrotes' };

/** Cents as the screens write them (`1,120.00`). */
export const money = (cents: number): string =>
  `${Math.trunc(cents / 100).toLocaleString('en-US')}.${String(Math.abs(cents) % 100).padStart(2, '0')}`;

/** The id of an active dimension value by its code, read through the pickers' lookup (UC-DIM-005: the cashier holds no `dimension.read`). */
export async function dimensionId(page: Page, kind: 'cost-centers' | 'business-lines', code: string): Promise<string> {
  const answer = await page.request.get(`/api/v1/dimension-lookup/${kind}?size=200`);
  const found = ((await answer.json()) as { items: { id: string; code: string }[] }).items.find((item) => item.code === code);
  if (!found) throw new Error(`${kind} ${code} not found`);
  return found.id;
}

/** A customer of the company by its legal name, with its receivables balance when the page's user may read it. */
export async function customerByName(
  page: Page,
  name: string
): Promise<{ id: string; code: string; creditLimit: number; receivablesBalance: number | null }> {
  const answer = await page.request.get(`/api/v1/customers?q=${encodeURIComponent(name)}&size=200`);
  const found = (
    (await answer.json()) as {
      items: { id: string; code: string; legalName: string; creditLimit: number; receivablesBalance: number | null }[];
    }
  ).items.find((item) => item.legalName === name);
  if (!found) throw new Error(`customer ${name} not found`);
  return found;
}

/** The company's consumer final (BR-CLI-007). */
export async function finalConsumerId(page: Page): Promise<string> {
  const answer = await page.request.get('/api/v1/customers?status=ACTIVO&size=200');
  const found = ((await answer.json()) as { items: { id: string; finalConsumer: boolean }[] }).items.find((item) => item.finalConsumer);
  if (!found) throw new Error('no consumer final');
  return found.id;
}

export interface SaleLineSpec {
  readonly code: string;
  /** Whole units. */
  readonly units: number;
  /** Cents; the tier price when left out (UC-SAL-003 A9). */
  readonly unitPrice?: number;
  /** Slice 12d (BR-SAL-023): the supervisor's proof of a [unitPrice] other than the list price. */
  readonly priceCosignatureId?: string;
}

/**
 * 7d (BR-POS-004): a cash sale in "Caja" or by card, and a cash receipt, need the user's own open cash session at the branch. The
 * session of [page]'s user at [branch] (an id), opened through the API on a free terminal with a float of 0 when there is none (UC-POS-003), and left
 * open: the e2e stack is seeded afresh for each run, the specs run one at a time, and only a balanced close works in the demo
 * (the `CASH_DIFFERENCE` role is unnamed, db/seeds/README.md). The session screens' own specs use the seeded cashiers instead
 * (`sales.cash.spec.ts`, `sales.counter.spec.ts`), so they never meet these sessions.
 */
export async function ensureCashSession(page: Page, branch: string): Promise<string> {
  const open = await page.request.get(`/api/v1/cash-sessions?mine=true&status=ABIERTA&branchId=${branch}`);
  if (!open.ok()) throw new Error(`listing the cash sessions answered ${open.status()}: ${await open.text()}`);
  const found = ((await open.json()) as { items: { id: string }[] }).items[0];
  if (found) return found.id;
  const answer = await page.request.post('/api/v1/cash-sessions', {
    data: { branchId: branch, terminalId: await freeTerminal(page, branch), openingFloat: 0 },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`opening a cash session answered ${answer.status()}: ${await answer.text()}`);
  return ((await answer.json()) as { id: string }).id;
}

/**
 * Issues a sale through the API as [page]'s user (the seller or the accountant) with a fresh `Idempotency-Key`: dated today (or
 * [options.saleDate]), at 0101 with the cost centre and business line the sales account requires; on credit to [customerId], or
 * cash in "Caja" through the user's open cash session there (7d, [ensureCashSession]).
 */
export async function issueSale(
  page: Page,
  options: {
    customerId: string;
    condition: 'CREDITO' | 'CONTADO';
    lines: readonly SaleLineSpec[];
    discount?: number;
    /** Slice 12d (BR-SAL-023): the supervisor's proof of [discount], from [coSignDiscount]. */
    discountCosignatureId?: string;
    /** The sale date, today by default; an earlier one gives an earlier due date (the receipts' "oldest first", UC-SAL-009). */
    saleDate?: string;
  }
): Promise<SaleJson> {
  const lines = [];
  for (const line of options.lines) {
    const product = await productByCode(page, line.code);
    lines.push({
      productId: product.id,
      quantity: line.units * 1000,
      ...(line.unitPrice ? { unitPrice: line.unitPrice } : {}),
      ...(line.priceCosignatureId ? { priceCosignatureId: line.priceCosignatureId } : {})
    });
  }
  const branch = await branchId(page, SALE_BRANCH);
  // 7d: a cash sale in "Caja" is counted in the issuer's open cash session at the branch.
  if (options.condition === 'CONTADO') await ensureCashSession(page, branch);
  const answer = await page.request.post('/api/v1/sales', {
    data: {
      customerId: options.customerId,
      saleDate: options.saleDate ?? today(),
      branchId: branch,
      costCenterId: await dimensionId(page, 'cost-centers', COST_CENTER.code),
      businessLineId: await dimensionId(page, 'business-lines', BUSINESS_LINE.code),
      condition: options.condition,
      ...(options.condition === 'CONTADO' ? { receivedIn: { kind: 'CASH' } } : {}),
      ...(options.discount ? { discount: options.discount } : {}),
      ...(options.discountCosignatureId ? { discountCosignatureId: options.discountCosignatureId } : {}),
      lines
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`issuing a sale answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as SaleJson;
}

export async function saleOf(page: Page, id: string): Promise<SaleJson> {
  return (await (await page.request.get(`/api/v1/sales/${id}`)).json()) as SaleJson;
}

/**
 * Voids the sales as [page]'s user (the finance manager) unless already annulled; the cleanup of every spec that issues one. The
 * simulated certifier succeeds by default on the e2e stack, so a sale of the spec is certified and its void completes in the request.
 */
export async function voidSales(page: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of [...ids].reverse()) {
    if (!id) continue;
    const sale = await saleOf(page, id);
    if (sale.felStatus !== 'CERTIFICADO') continue;
    const answer = await page.request.post(`/api/v1/sales/${id}/void`, {
      // A sale of goods says what happened to them (UC-SAL-004 E23); "never left" needs no warehouse receipt.
      data: { reason: 'Limpieza de la prueba e2e', ...(sale.voidReturnsGoods ? { goodsOutcome: 'NO_SALIO' } : {}) },
      headers: await headers(page, { 'If-Match': `"${sale.version}"`, 'Idempotency-Key': crypto.randomUUID() })
    });
    if (!answer.ok()) throw new Error(`voiding ${sale.number} answered ${answer.status()}: ${await answer.text()}`);
  }
}

/**
 * "Anular venta" of a sale of goods, on screen (UC-SAL-004 E23): the reason, what happened to the goods by its option's words, the
 * warehouse's receipt when [reference] names one, and the confirm.
 */
export async function voidGoodsSale(page: Page, reason: string, outcome: string, reference?: string): Promise<void> {
  const dialog = page.getByRole('dialog');
  await dialog.getByRole('textbox', { name: /Motivo de la anulación/ }).fill(reason);
  await dialog.getByTestId('goods-outcome').getByRole('radio', { name: outcome }).check();
  if (reference) await dialog.getByTestId('goods-reference').getByRole('textbox').fill(reference);
  await dialog.getByRole('button', { name: 'Anular venta', exact: true }).click();
  await expect(dialog).toHaveCount(0);
}

/**
 * Slice 12d (BR-SAL-023, UC-AUTH-015): the store supervisor (SUPERVISOR_TIENDA since slice 15b, `price_override.approve`) authorises a manual discount for
 * [page]'s user, through the API, at 0101; the proof's id, which lives 5 minutes. The password is the demo's, read from the
 * environment like the sign-in's.
 */
export async function coSignDiscount(page: Page, options: { customerId: string; subtotal: number; discount: number }): Promise<string> {
  const answer = await page.request.post('/api/v1/auth/co-signatures', {
    data: {
      purpose: 'SALE_DISCOUNT',
      subject: { branchId: await branchId(page, SALE_BRANCH), ...options },
      reason: 'Descuento autorizado en la prueba e2e',
      email: USERS.supervisor,
      password: password()
    },
    headers: await headers(page)
  });
  if (answer.status() !== 201) throw new Error(`co-signing a discount answered ${answer.status()}: ${await answer.text()}`);
  return ((await answer.json()) as { id: string }).id;
}

/**
 * Slice 12d: the supervisor's modal ("Autorización del supervisor") is open on [page]; the store supervisor types their email,
 * the demo password and [reason], [price] first when the modal asks for one (the counter's "Cambiar precio"), and authorises.
 */
export async function supervisorSigns(page: Page, reason: string, price?: string): Promise<void> {
  const dialog = page.getByRole('dialog', { name: 'Autorización del supervisor' });
  // The dialog focuses its first field once it has opened; typing before that can land in the wrong field.
  await expect(dialog.locator('input').first()).toBeFocused();
  if (price !== undefined) await dialog.getByTestId('cosign-price').locator('input').fill(price);
  await dialog.getByTestId('cosign-email').locator('input').fill(USERS.supervisor);
  await dialog.getByTestId('cosign-password').locator('input').fill(password());
  await dialog.getByTestId('cosign-reason').locator('input').fill(reason);
  await dialog.getByTestId('cosign-submit').getByRole('button').click();
  await expect(dialog).toHaveCount(0);
}
