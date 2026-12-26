import { type Page } from '@playwright/test';
import { headers } from './api';
import { branchId, productByCode } from './inventory';
import { BUSINESS_LINE, COST_CENTER, SALE_BRANCH, type SaleJson, dimensionId, finalConsumerId } from './sales';
import { freeTerminal } from './terminals';

/** Cash session fields the specs read (UC-POS-002). */
export interface CashSessionJson {
  id: string;
  number: string;
  version: number;
  status: 'ABIERTA' | 'EN_REVISION' | 'CERRADA';
  branch: { id: string; code: string };
  openingFloat: number;
  cashSales: number;
  cardSales: number;
  deposits: number;
  expectedCash: number;
  pendingCertification: number;
  countedCash: number | null;
  difference: number | null;
  closeEntry: { id: string; number: string } | null;
  cashDeposits:
    | {
        id: string;
        version: number;
        amount: number;
        credited: number;
        slipReference: string;
        status: string;
        entry: { number: string };
        corrections: CorrectionJson[];
      }[]
    | null;
  depositAccounts: { id: string; name: string; bankName: string }[] | null;
}

/** A deposit's correction as UC-POS-002 lists it (10a-2, UC-POS-010). */
export interface CorrectionJson {
  id: string;
  version: number;
  kind: 'OTRA_CUENTA' | 'FALTANTE' | 'SOBRANTE';
  amount: number;
  status: 'REGISTRADA' | 'ANULADA';
  entry: { id: string; number: string };
  reversal: { id: string; number: string } | null;
}

/** A slip reference no other deposit of the run has (UC-POS-004: 1 to 30 letters, digits and dashes). */
export const freshSlip = (): string => `BOL-E2E-${Date.now()}`;

export async function sessionOf(page: Page, id: string): Promise<CashSessionJson> {
  const answer = await page.request.get(`/api/v1/cash-sessions/${id}`);
  if (!answer.ok()) throw new Error(`reading the cash session answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as CashSessionJson;
}

/**
 * Opens a cash session of [page]'s user at the sales' branch (0101) on a free terminal through the API (UC-POS-003), with [float]
 * cents; [branch] is 0101's id when the caller read it already (a user without `stock.read`, the treasurer, cannot read it).
 */
export async function openSession(page: Page, float = 0, branch?: string): Promise<CashSessionJson> {
  branch ??= await branchId(page, SALE_BRANCH);
  const answer = await page.request.post('/api/v1/cash-sessions', {
    data: { branchId: branch, terminalId: await freeTerminal(page, branch), openingFloat: float },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`opening a cash session answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as CashSessionJson;
}

/** How long a close waits for a sale of the session that the certifier has not answered yet (BR-SAL-010's worker finishes it). */
const CERTIFICATION_WAIT_MS = 20_000;

/**
 * Closes a session of [page]'s user through the API with the count equal to its expected cash (UC-POS-005 A1: no entry). A sale the
 * certifier has not answered yet refuses the close (`POS_SALES_PENDING_CERTIFICATION`); on a busy machine that lasts a moment, so only
 * that answer is tried again, for a limited time.
 */
export async function closeBalanced(page: Page, id: string): Promise<void> {
  const until = Date.now() + CERTIFICATION_WAIT_MS;
  for (;;) {
    const session = await sessionOf(page, id);
    if (session.status !== 'ABIERTA') return;
    if (session.expectedCash < 0) throw new Error(`${session.number} expects ${session.expectedCash}: it cannot close balanced`);
    const answer = await page.request.post(`/api/v1/cash-sessions/${id}/close`, {
      data: { countedCash: session.expectedCash, expectedCash: session.expectedCash },
      headers: await headers(page, { 'If-Match': `"${session.version}"`, 'Idempotency-Key': crypto.randomUUID() })
    });
    if (answer.ok()) return;
    const text = await answer.text();
    if (!text.includes('"POS_SALES_PENDING_CERTIFICATION"') || Date.now() > until) {
      throw new Error(`closing ${session.number} answered ${answer.status()}: ${text}`);
    }
    await page.waitForTimeout(500);
  }
}

/**
 * Closes every open session of [page]'s user, balanced: the first and the last step of each session spec, so a spec that failed
 * half-way never leaves the cashier an open session the next "Abrir caja" would meet (BR-POS-001).
 */
export async function closeOpenSessions(page: Page): Promise<void> {
  const answer = await page.request.get('/api/v1/cash-sessions?mine=true&status=ABIERTA&size=200');
  if (!answer.ok()) throw new Error(`listing the cash sessions answered ${answer.status()}: ${await answer.text()}`);
  for (const item of ((await answer.json()) as { items: { id: string }[] }).items) await closeBalanced(page, item.id);
}

/**
 * A cash sale of [units] of AB-002 to the consumer final through the API as [page]'s user (the cashier), at 0101 through the user's
 * open session there: in "Caja" (with [tendered] cents) or by card (UC-SAL-003 A11).
 */
export async function counterSale(page: Page, units: number, kind: 'CASH' | 'CARD' = 'CASH', tendered?: number): Promise<SaleJson> {
  const product = await productByCode(page, 'AB-002');
  const answer = await page.request.post('/api/v1/sales', {
    data: {
      customerId: await finalConsumerId(page),
      saleDate: new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Guatemala' }).format(new Date()),
      branchId: await branchId(page, SALE_BRANCH),
      costCenterId: await dimensionId(page, 'cost-centers', COST_CENTER.code),
      businessLineId: await dimensionId(page, 'business-lines', BUSINESS_LINE.code),
      condition: 'CONTADO',
      // Slice 15b (BR-POS-011): a card sale names its voucher's authorisation.
      receivedIn: kind === 'CARD' ? { kind, reference: `VOU-${Date.now()}` } : { kind },
      ...(tendered !== undefined ? { cashTendered: tendered } : {}),
      lines: [{ productId: product.id, quantity: units * 1000 }]
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`issuing a counter sale answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as SaleJson;
}

/**
 * The bank account the specs deposit into: "BI Monetaria principal", which has movements for good (support/receipts.ts), so a deposit
 * changes nothing the treasury specs read about the other one.
 */
export const DEPOSIT_BANK = 'BI Monetaria principal';

/** A deposit of [amount] cents from the session into [DEPOSIT_BANK], through the API as its cashier (UC-POS-004). */
export async function deposit(page: Page, id: string, amount: number, slip = freshSlip()): Promise<CashSessionJson> {
  const session = await sessionOf(page, id);
  const account = session.depositAccounts?.find((item) => item.name === DEPOSIT_BANK);
  if (!account) throw new Error(`${session.number} does not offer ${DEPOSIT_BANK} to deposit into`);
  const answer = await page.request.post(`/api/v1/cash-sessions/${id}/deposits`, {
    data: { bankAccountId: account.id, amount, slipReference: slip },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`depositing answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as CashSessionJson;
}

/**
 * Closes the session of [page]'s user (its cashier) through the API with [counted] cents and [notes] (UC-POS-005): a difference above
 * the company's limit leaves it `EN_REVISION` (A6), within it posts at once.
 */
export async function closeCounted(page: Page, id: string, counted: number, notes: string): Promise<CashSessionJson> {
  const session = await sessionOf(page, id);
  const answer = await page.request.post(`/api/v1/cash-sessions/${id}/close`, {
    data: { countedCash: counted, expectedCash: session.expectedCash, notes },
    headers: await headers(page, { 'If-Match': `"${session.version}"`, 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok()) throw new Error(`closing ${session.number} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as CashSessionJson;
}

/**
 * Reviews a close waiting for review (UC-POS-007) through the API as [page]'s user (a supervisor: neither its cashier nor who counted
 * it); nothing happens when the session is no longer in review, so a `finally` can always call it. A confirmed shortage names its
 * bearer (BR-POS-013, slice 15b stage 4): [bearer], the company by default; an overage and a rejection name none.
 */
export async function reviewClose(
  page: Page,
  id: string,
  decision: 'CONFIRM' | 'REJECT',
  reason: string,
  bearer: 'CASHIER' | 'COMPANY' = 'COMPANY'
): Promise<void> {
  const session = await sessionOf(page, id);
  if (session.status !== 'EN_REVISION') return;
  const shortage = decision === 'CONFIRM' && (session.difference ?? 0) < 0;
  const answer = await page.request.post(`/api/v1/cash-sessions/${id}/review`, {
    data: shortage ? { decision, reason, bearer } : { decision, reason },
    headers: await headers(page, { 'If-Match': `"${session.version}"`, 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok()) throw new Error(`reviewing ${session.number} answered ${answer.status()}: ${await answer.text()}`);
}

/** The first demo company's seeded cash-difference limit, Q0.00 (slice 15b, D6: every close with a difference is reviewed). */
export const SEEDED_LIMIT = 0;

/** The company's cash-difference limit (UC-POS-008, UC-POS-009) set to [limit] cents through the API as [page]'s user (`cash.configure`). */
export async function setDifferenceLimit(page: Page, limit: number): Promise<void> {
  const current = (await (await page.request.get('/api/v1/cash-settings')).json()) as { differenceLimit: number; version: number };
  if (current.differenceLimit === limit) return;
  const answer = await page.request.put('/api/v1/cash-settings', {
    data: { differenceLimit: limit },
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  if (!answer.ok()) throw new Error(`setting the difference limit answered ${answer.status()}: ${await answer.text()}`);
}

/**
 * A correction of a closed session's deposit through the API as [page]'s user (UC-POS-010: not the session's cashier), a shortage
 * or an overage of [amount] cents; answers the correction the session lists first for the deposit (the newest).
 */
export async function correctDeposit(
  page: Page,
  sessionId: string,
  depositId: string,
  kind: 'FALTANTE' | 'SOBRANTE',
  amount: number,
  reason: string
): Promise<CorrectionJson> {
  const answer = await page.request.post(`/api/v1/cash-sessions/${sessionId}/deposits/${depositId}/corrections`, {
    data: { kind, amount, reason },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`correcting the deposit answered ${answer.status()}: ${await answer.text()}`);
  const session = (await answer.json()) as CashSessionJson;
  return session.cashDeposits!.find((item) => item.id === depositId)!.corrections[0];
}

/**
 * Voids every live correction of the session's deposits through the API as [page]'s user (UC-POS-011: neither their author nor the
 * cashier): the cleanup of the correction specs. A correction is never deleted; its void reverses its entry.
 */
export async function voidCorrections(page: Page, sessionId: string | null): Promise<void> {
  if (!sessionId) return;
  const session = await sessionOf(page, sessionId);
  for (const item of session.cashDeposits ?? []) {
    for (const correction of item.corrections.filter((one) => one.status === 'REGISTRADA')) {
      const answer = await page.request.post(`/api/v1/cash-sessions/${sessionId}/deposits/${item.id}/corrections/${correction.id}/void`, {
        data: { reason: 'Limpieza de la prueba e2e' },
        headers: await headers(page, { 'If-Match': `"${correction.version}"` })
      });
      if (!answer.ok()) throw new Error(`voiding the correction answered ${answer.status()}: ${await answer.text()}`);
    }
  }
}
