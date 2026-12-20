import { type Browser, type Page, expect } from '@playwright/test';
import { headers } from './api';
import { type MemberJson } from './association';
import {
  BANK,
  CREDIT_PEOPLE,
  type DisbursementJson,
  bankAccountId,
  creditAuthorised,
  disburseByCheque,
  voidDisbursement,
  withPeople
} from './credit';
import { type LoanJson, loanById, todayGt } from './loans';
import { workbookOf } from './store-credit-xlsx';
import { USERS } from './session';
import { sheetCells } from './xlsx-read';

/** The people of a lot's story: the credit's, and who records the cheques, voids them and decides. `admin` holds every code. */
export const COLLECTION_PEOPLE = {
  ...CREDIT_PEOPLE,
  treasurer: USERS.asoTreasury,
  accountant: USERS.asoAccountant,
  admin: USERS.asoAdmin
};
export type CollectionPeople = Record<keyof typeof COLLECTION_PEOPLE, Page>;

/** The last day of this month in Guatemala as ISO. */
export function lastDayOfMonth(): string {
  const [year, month] = todayGt().split('-').map(Number);
  return new Date(Date.UTC(year, month, 0)).toISOString().slice(0, 10);
}

/**
 * True on the month's last day: a loan can then have no payment due in the month, so the specs that apply a lot are skipped.
 * A quote cannot be dated in the past (`ASO_DATE_PASSED`), so the only way to a payment due in the month's lot is a single
 * payment maturing later in it (`dueIn: 'month'`), and a return cannot be dated after today or before the lot's month.
 */
export const isLastDayOfMonth = (): boolean => todayGt() === lastDayOfMonth();

/** A loan the treasurer paid out by cheque: `VIGENTE`, its first instalment due this month. */
export interface LiveLoan {
  readonly loan: LoanJson;
  readonly member: MemberJson;
  readonly paid: DisbursementJson;
  /** The month of its first instalment, `YYYY-MM`. */
  readonly month: string;
}

/**
 * Takes a loan from a quote to `VIGENTE` through the API (the credit, the release, the cheque) as the people say, disbursed today.
 * `dueIn: 'plan'` (the default) is a financing in 24 instalments, the first one next month; `dueIn: 'month'` is a single-payment loan
 * (`BONO14` in December and January to June, `AGUINALDO` in July to November: BR-ASO-011) maturing on the month's last day, so
 * its one payment is due in this month's lot (not on the month's last day itself: see [isLastDayOfMonth]).
 */
export async function liveLoan(people: CollectionPeople, dueIn: 'plan' | 'month' = 'plan'): Promise<LiveLoan> {
  const month = Number(todayGt().split('-')[1]);
  const { loan, member } = await creditAuthorised(people, {
    bank: 'none',
    ...(dueIn === 'month'
      ? {
          quote: {
            product: month >= 7 && month <= 11 ? 'AGUINALDO' : 'BONO14',
            termMonths: undefined,
            method: undefined,
            maturity: lastDayOfMonth()
          }
        }
      : {})
  });
  const paid = await disburseByCheque(people.treasurer, loan, await bankAccountId(people.treasurer, BANK.industrial));
  const live = await loanById(people.treasurer, loan.id);
  expect(live.status).toBe('VIGENTE');
  return { loan: live, member, paid, month: live.plan!.instalments[0].dueOn.slice(0, 7) };
}

/** Puts a spec's loan back to `AUTORIZADO` (its payments voided first, as the accountant) when nothing else holds it. */
export async function releaseLoan(people: CollectionPeople, live: LiveLoan): Promise<void> {
  const current = await loanById(people.accountant, live.loan.id);
  for (const payment of current.payments ?? []) {
    if (payment.status === 'REGISTRADO' && payment.kind !== 'LOTE' && payment.version != null)
      await voidPayment(people.accountant, payment as never);
  }
  const after = await loanById(people.accountant, live.loan.id);
  if (after.status === 'VIGENTE' && (after.disbursement?.paymentsApplied ?? 0) === 0) await voidDisbursement(people.accountant, live.paid);
}

/** A payment as the API answers it: the fields the specs use. */
export interface PaymentJson {
  id: string;
  number: string;
  kind: string;
  amount: number;
  interest: number;
  capital: number;
  version: number;
}

/** A manual payment through the API (UC-ASO-069) as [page]'s user. */
export async function recordPayment(
  page: Page,
  loan: LoanJson,
  kind: 'CUOTA' | 'RECUPERACION' | 'ABONO_CAPITAL',
  amount: number,
  reason?: string
): Promise<PaymentJson> {
  const answer = await page.request.post(`/api/v1/association/loans/${loan.id}/payments`, {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: {
      kind,
      amount,
      paidOn: todayGt(),
      reference: `REC-${Date.now()}${Math.floor(Math.random() * 90 + 10)}`,
      ...(reason ? { reason } : {})
    }
  });
  expect(answer.status(), await answer.text()).toBe(201);
  return (await answer.json()) as PaymentJson;
}

/** Voids a payment through the API as [page]'s user, who did not record it (UC-ASO-070). */
export async function voidPayment(page: Page, payment: Pick<PaymentJson, 'id' | 'version'>, reason = 'Cierre de prueba'): Promise<void> {
  const answer = await page.request.post(`/api/v1/association/payments/${payment.id}/void`, {
    headers: await headers(page, { 'If-Match': `"${payment.version}"` }),
    data: { reason }
  });
  expect(answer.status(), await answer.text()).toBe(200);
}

/** A lot as the specs read it (`AssociationLotResponse`). */
export interface LotJson {
  id: string;
  number: string;
  status: string;
  version: number;
  month: string;
  rowCount: number;
  expectedTotal: number;
  cancelPending: boolean;
  rows: { loanId: string; loanNumber: string; instalment: number; expected: number }[];
  returns: { id: string; clean: boolean; last: boolean; errorCount: number; payrollEntryTotal: number }[];
  payments: { number: string; loanNumber: string; amount: number }[];
}

export async function lotById(page: Page, id: string): Promise<LotJson> {
  const answer = await page.request.get(`/api/v1/association/deduction-lots/${id}`);
  expect(answer.status()).toBe(200);
  return (await answer.json()) as LotJson;
}

/** Issues the month's lot through the API as [page]'s user (UC-ASO-060 previews, UC-ASO-061 issues what it showed). */
export async function issueLot(page: Page, month: string): Promise<LotJson> {
  const preview = await page.request.get(`/api/v1/association/deduction-lots/preview?month=${month}`);
  expect(preview.status()).toBe(200);
  const shown = (await preview.json()) as {
    rows: { loanId: string; loanVersion: number; instalment: number; expected: number }[];
  };
  const answer = await page.request.post('/api/v1/association/deduction-lots', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: {
      month,
      loans: shown.rows.map((row) => ({ loanId: row.loanId, version: row.loanVersion, instalment: row.instalment, expected: row.expected }))
    }
  });
  expect(answer.status(), await answer.text()).toBe(201);
  return (await answer.json()) as LotJson;
}

async function lotWrite(page: Page, lot: LotJson, path: string, data?: Record<string, unknown>): Promise<LotJson> {
  const current = await lotById(page, lot.id);
  const answer = await page.request.post(`/api/v1/association/deduction-lots/${lot.id}/${path}`, {
    headers: await headers(page, {
      'If-Match': `"${current.version}"`,
      ...(path === 'apply' ? { 'Idempotency-Key': crypto.randomUUID() } : {})
    }),
    ...(data ? { data } : {})
  });
  expect(answer.status(), `${path}: ${await answer.text()}`).toBe(200);
  return lotById(page, lot.id);
}

export const sendLot = (page: Page, lot: LotJson, reference = `ENV-${Date.now()}`): Promise<LotJson> =>
  lotWrite(page, lot, 'send', { reference });

/** A lot's cancellation: asked by [requester] (`association_lot.cancel`) and approved by [approver], another person (UC-ASO-067, 068). */
export async function cancelLot(requester: Page, approver: Page, lot: LotJson): Promise<LotJson> {
  await lotWrite(requester, lot, 'cancel', { reason: 'Cierre de prueba' });
  return lotWrite(approver, lot, 'cancel/approve');
}

/** The lot's own XLSX, as the server built it (UC-ASO-063): the presigned link is read from the test runner, not the browser. */
export async function lotFile(page: Page, lot: LotJson): Promise<Buffer> {
  const link = await page.request.get(`/api/v1/association/deduction-lots/${lot.id}/file`);
  expect(link.status()).toBe(200);
  const { url } = (await link.json()) as { url: string };
  const bytes = await fetch(url);
  expect(bytes.ok).toBe(true);
  return Buffer.from(await bytes.arrayBuffer());
}

/** What HR deducted of one loan: [amount] in cents (0 allowed) and, when it is less than asked, the reason. */
export interface Deduction {
  readonly amount: number;
  readonly reason?: string;
}

/**
 * HR's return: the lot's own file with column I (Descontado) and J (Motivo) filled from [deductions] by loan number (the
 * requested amount when a loan has none), written as a one-sheet workbook with the headers unchanged (BR-ASO-025). The rows start
 * at 6, under the headers of row 5; every cell A-H is copied as the file holds it.
 */
export function returnWorkbook(file: Buffer, deductions: Readonly<Record<string, Deduction>> = {}): Buffer {
  const cells = sheetCells(file);
  const out: Record<string, string | number> = {};
  for (const [reference, cell] of cells) out[reference] = cell.numeric ? Number(cell.text) : cell.text;
  for (const [reference, cell] of cells) {
    const row = Number(reference.replace(/^[A-Z]+/, ''));
    if (!reference.startsWith('D') || row < 6) continue;
    const loan = cell.text;
    const requested = Math.round(Number(cells.get(`H${row}`)!.text) * 100);
    const taken = deductions[loan] ?? { amount: requested };
    out[`I${row}`] = taken.amount / 100;
    if (taken.reason) out[`J${row}`] = taken.reason;
  }
  return workbookOf('Descuentos', out);
}

/** The rows of a lot's file as `{loan number: requested cents}`, to build a return from. */
export function requestedOf(file: Buffer): Record<string, number> {
  const cells = sheetCells(file);
  const result: Record<string, number> = {};
  for (const [reference, cell] of cells) {
    const row = Number(reference.replace(/^[A-Z]+/, ''));
    if (reference.startsWith('D') && row >= 6) result[cell.text] = Math.round(Number(cells.get(`H${row}`)!.text) * 100);
  }
  return result;
}

/** Uploads HR's return through the API (UC-ASO-074 asks, the runner sends, UC-ASO-065 confirms); answers the confirm's status and body. */
export async function uploadReturn(
  page: Page,
  lot: LotJson,
  bytes: Buffer,
  entry: { reference?: string; date?: string; total: number }
): Promise<{ status: number; body: unknown }> {
  const asked = await page.request.post(`/api/v1/association/deduction-lots/${lot.id}/returns/upload`, {
    headers: await headers(page),
    data: { contentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', size: bytes.length }
  });
  expect(asked.status(), await asked.text()).toBe(201);
  const upload = (await asked.json()) as { uploadId: string; retorno: { url: string; headers: Record<string, string> } };
  const sent = await fetch(upload.retorno.url, { method: 'PUT', headers: upload.retorno.headers, body: new Uint8Array(bytes) });
  expect(sent.ok).toBe(true);
  const answer = await page.request.post(`/api/v1/association/deduction-lots/${lot.id}/returns`, {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: {
      uploadId: upload.uploadId,
      payrollEntryReference: entry.reference ?? `POL-${Date.now()}${Math.floor(Math.random() * 90 + 10)}`,
      payrollEntryDate: entry.date ?? todayGt(),
      payrollEntryTotal: entry.total
    }
  });
  return { status: answer.status(), body: await answer.json() };
}

/** A fresh file path for the browser's upload: the bytes as a file the page can pick. */
export const asFile = (bytes: Buffer, name = `retorno-${Date.now()}.xlsx`) => ({
  name,
  mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  buffer: bytes
});

export { withPeople, type Browser };
