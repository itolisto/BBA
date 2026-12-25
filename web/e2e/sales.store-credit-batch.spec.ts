import { readFile } from 'node:fs/promises';
import { type Page, expect, test } from '@playwright/test';
import { today } from './support/api';
import { openMenuEntry } from './support/menu';
import { recordReceipt } from './support/receipts';
import { USERS } from './support/session';
import { money } from './support/sales';
import { ensureMatrixInForce } from './support/store-credit';
import { returnedWorkbook } from './support/store-credit-xlsx';
import { personPage } from './support/suppliers';

// V270 build, slice A2: "Descuentos por planilla", its tabs "Condensado para RR. HH." and "Cédula analítica" (UC-SAL-050..059), against
// the seed 190: the invented associate DEMO-0001 with one certified credit sale dated in an earlier open month, so the current month's
// batch has its first instalments due. A batch cannot be undone (an emitted one waits for its return, an applied one is final) and the
// month takes one, so the specs run one after the other in this order and each builds on the one before: the reconciliation first (a
// held invoice is not in a batch), then the emission, the barred application, the return and the application. The stack is the e2e
// stack of this run (a fresh seeded tenant): a second run on the same stack finds the month's batch applied and stops at the first
// check that needs an empty month. The receipt of TC-SAL-057-01 is not voided: its outside payment is what the reconciliation covers,
// and voiding it would hold the invoice again. Only this file reads the associate.

test.describe.configure({ mode: 'serial' });

const SAP = 'DEMO-0001';
const MONTH = today().slice(0, 7);
/** The outside payment of TC-SAL-057-01, in cents: a transfer recorded as the treasurer on the associate's invoice. */
const OUTSIDE = 1000;
/** Cents as the money inputs take them (`1500.00`, no thousands separator). */
const plain = (cents: number): string => `${Math.trunc(cents / 100)}.${String(cents % 100).padStart(2, '0')}`;
/** What RR.HH. deducts short of the Souvenirs it was sent in TC-SAL-056-01, in cents (the whole sent amount when it is less). */
const SHORT_BY = 5000;

interface PlanJson {
  customer: { id: string; employeeCode: string | null };
  sale: { id: string; number: string };
  groceries: number;
  souvenirs: number;
}

interface PreviewJson {
  month: string;
  batch: { id: string; status: string } | null;
  canEmit: boolean;
  associates: { employeeCode: string | null; customerCode: string; groceries: number; souvenirs: number; total: number }[];
  totals: { groceries: number; souvenirs: number; total: number; associates: number };
  holds: { saleNumber: string; reasons: string[]; liftable: boolean }[];
}

interface BatchJson {
  id: string;
  month: string;
  status: 'EMITIDA' | 'APLICADA';
  version: number;
  emittedBy: string;
  total: number;
  returnTotal: number | null;
  received: number | null;
  reference: string | null;
  associates: { employeeCode: string | null; customerCode: string; sentGroceries: number; sentSouvenirs: number }[];
  receipts: { receiptId: string; amount: number }[];
}

const TAB = '/ventas/descuentos-por-planilla?vista=condensado';

/** The associate's plan of the month through the API as [page]'s user (`store_credit.read`). */
async function planOf(page: Page): Promise<PlanJson> {
  const answer = await page.request.get(`/api/v1/store-credit/plans?month=${MONTH}&size=200`);
  expect(answer.ok(), 'listing the plans').toBe(true);
  const plan = ((await answer.json()) as { items: PlanJson[] }).items.find((item) => item.customer.employeeCode === SAP);
  if (!plan) throw new Error(`no plan of ${SAP} in ${MONTH}: is seed 190 loaded?`);
  return plan;
}

async function previewOf(page: Page): Promise<PreviewJson> {
  const answer = await page.request.get(`/api/v1/store-credit-batches/preview?month=${MONTH}`);
  expect(answer.ok(), 'the preview').toBe(true);
  return (await answer.json()) as PreviewJson;
}

async function batchOf(page: Page, id: string): Promise<BatchJson> {
  const answer = await page.request.get(`/api/v1/store-credit-batches/${id}`);
  expect(answer.ok(), 'the batch').toBe(true);
  return (await answer.json()) as BatchJson;
}

/** The batch of the month, which must exist. */
async function monthBatch(page: Page): Promise<BatchJson> {
  const preview = await previewOf(page);
  if (!preview.batch) throw new Error(`no batch for ${MONTH}: the specs of this file run in order on a fresh stack`);
  return batchOf(page, preview.batch.id);
}

/** The tab "Condensado para RR. HH." of the month, from the menu entry. */
async function openBatchTab(page: Page): Promise<void> {
  await openMenuEntry(page, 'payroll-deductions');
  await expect(page.getByRole('heading', { name: 'Descuentos por planilla', level: 1 })).toBeVisible();
  await page.getByTestId('tab-condensado').click();
  await expect(page).toHaveURL(/vista=condensado/);
}

test('TC-SAL-057-01 a held invoice is reconciled', async ({ browser }) => {
  await ensureMatrixInForce(browser);
  const treasury = await personPage(browser, USERS.treasury);
  const commercial = await personPage(browser, USERS.commercial);
  try {
    const plan = await planOf(commercial);

    // An ordinary receipt by transfer on the invoice: money collected outside the batch holds the invoice (BR-SAL-047).
    await recordReceipt(treasury, {
      customerId: plan.customer.id,
      applications: [{ saleId: plan.sale.id, amount: OUTSIDE }]
    });
    expect((await previewOf(commercial)).holds.map((hold) => hold.saleNumber)).toContain(plan.sale.number);

    await openBatchTab(commercial);
    const hold = commercial.locator(`[data-testid="hold-row"][data-sale="${plan.sale.number}"]`);
    await expect(commercial.getByTestId('holds')).toBeVisible();
    await expect(hold).toContainText('Pago fuera de la planilla');
    await expect(commercial.getByTestId('associate-row').filter({ hasText: SAP })).toHaveCount(0);

    // "Conciliar": all the outside money was Abarrotes; the reason is written.
    await hold.getByTestId('reconcile-hold').getByRole('button').click();
    const dialog = commercial.getByRole('dialog');
    await dialog.getByTestId('reconcile-groceries').getByRole('textbox').fill(plain(OUTSIDE));
    await dialog.getByTestId('reconcile-souvenirs').getByRole('textbox').fill('0.00');
    await dialog.getByTestId('reconcile-reason').getByRole('textbox').fill('Pagó en caja de la tienda');
    await dialog.getByTestId('confirm-reconcile').getByRole('button').click();
    await expect(dialog).toHaveCount(0);

    // The invoice leaves the holds and the associate is sent what is left of the Abarrotes.
    await expect(commercial.getByTestId('holds')).toHaveCount(0);
    const row = commercial.getByTestId('associate-row').filter({ hasText: SAP });
    await expect(row).toHaveCount(1);
    await expect(row.getByTestId('associate-groceries')).toHaveText(money(plan.groceries - OUTSIDE));
    const preview = await previewOf(commercial);
    expect(preview.holds).toHaveLength(0);
    expect(preview.associates.find((associate) => associate.employeeCode === SAP)?.groceries).toBe(plan.groceries - OUTSIDE);
  } finally {
    await treasury.context().close();
    await commercial.context().close();
  }
});

test('TC-SAL-053-01 the commercial manager emits the month and downloads the workbook', async ({ browser }) => {
  const commercial = await personPage(browser, USERS.commercial);
  try {
    const before = await previewOf(commercial);
    expect(before.batch, `a batch of ${MONTH} already exists on this stack`).toBeNull();
    expect(before.canEmit).toBe(true);
    await openBatchTab(commercial);

    // The tiles say what is due: Abarrotes and Souvenirs of the associate, and the one associate.
    await expect(commercial.getByTestId('tile-groceries')).toContainText(money(before.totals.groceries));
    await expect(commercial.getByTestId('tile-souvenirs')).toContainText(money(before.totals.souvenirs));
    await expect(commercial.getByTestId('tile-total')).toContainText(money(before.totals.total));
    await expect(commercial.getByTestId('tile-associates')).toContainText(String(before.totals.associates));
    expect(before.totals.souvenirs).toBeGreaterThan(0);
    await expect(commercial.getByTestId('associate-row').filter({ hasText: SAP })).toHaveCount(1);

    // "Generar planilla para RR. HH. (.xlsx)" emits and then downloads the file.
    const download = commercial.waitForEvent('download');
    await commercial.getByTestId('emit-batch').getByRole('button').click();
    await commercial.getByRole('dialog').getByRole('button', { name: 'Generar planilla', exact: true }).click();
    const file = await download;
    expect(file.suggestedFilename()).toBe(`planilla-descuentos-${MONTH}.xlsx`);
    const bytes = await readFile((await file.path()) ?? '');
    expect(bytes.subarray(0, 2).toString('latin1')).toBe('PK');
    // The workbook is stored (not compressed): the sheet's name and the associate's SAP code are readable in it.
    expect(bytes.toString('utf8')).toContain('PLANILLA');
    expect(bytes.toString('utf8')).toContain(SAP);

    // The batch is "Emitida", in the history, and the month takes no other (BR-SAL-048).
    await expect(commercial.getByTestId('batch-status')).toHaveText('Emitida');
    await expect(commercial.getByTestId('download-batch')).toBeVisible();
    await expect(commercial.getByTestId('emit-batch')).toHaveCount(0);
    await expect(commercial.locator(`[data-testid="history-row"][data-month="${MONTH}"]`)).toHaveAttribute('data-status', 'EMITIDA');
    const batch = await monthBatch(commercial);
    expect(batch.status).toBe('EMITIDA');
    expect(batch.total).toBe(before.totals.total);

    // "Descargar planilla emitida" brings the same file back.
    const again = commercial.waitForEvent('download');
    await commercial.getByTestId('download-batch').getByRole('button').click();
    expect((await again).suggestedFilename()).toBe(`planilla-descuentos-${MONTH}.xlsx`);

    // The emitter holds no `store_credit.post`: no "Aplicar pago" at all.
    await expect(commercial.getByTestId('apply-payment')).toHaveCount(0);
  } finally {
    await commercial.context().close();
  }
});

test('TC-SAL-056-02 the emitter cannot apply the payment', async ({ browser }) => {
  // `admin@` holds both `store_credit.prepare` and `.post`, but the batch of this month was emitted by `comercial@` (TC-SAL-053-01)
  // and a batch cannot be emitted twice nor undone. To reach the state "the signed-in user emitted it" the page's read of the batch
  // is rewritten (`page.route`): its `emittedBy` becomes the administrator's own id. The server stays the control: the same user
  // is refused with 403 SAL_STORE_CREDIT_EMITTER_NOT_APPLY (UC-SAL-056 E3, TC-SAL-056-03 of the api layer).
  const admin = await personPage(browser, USERS.admin);
  try {
    const me = (await (await admin.request.get('/api/v1/me')).json()) as { user: { id: string } };
    await admin.route(/\/api\/v1\/store-credit-batches\/[0-9a-f-]{36}$/, async (route) => {
      if (route.request().method() !== 'GET') return route.continue();
      const answer = await route.fetch();
      const body = (await answer.json()) as BatchJson;
      return route.fulfill({ response: answer, json: { ...body, emittedBy: me.user.id } });
    });
    await openBatchTab(admin);
    await expect(admin.getByTestId('batch-status')).toHaveText('Emitida');
    await expect(admin.getByTestId('apply-payment').getByRole('button')).toBeDisabled();
    await expect(admin.getByTestId('apply-barred')).toContainText('Quien emitió la planilla no puede aplicarla');
  } finally {
    await admin.context().close();
  }
});

test('TC-SAL-056-25 a return that deducts nothing offers to close the batch, after a confirmation', async ({ browser }) => {
  // The month takes one batch and a closed one is final, so the close is confirmed by no spec (TC-SAL-056-19, api layer, does): the
  // dialog is cancelled here and TC-SAL-056-01 replaces this return with the real one.
  const commercial = await personPage(browser, USERS.commercial);
  const treasury = await personPage(browser, USERS.treasury);
  try {
    const batch = await monthBatch(commercial);
    await openBatchTab(commercial);
    await commercial
      .getByTestId('return-upload')
      .locator('input[type=file]')
      .setInputFiles({
        name: 'devuelta.xlsx',
        mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
        buffer: returnedWorkbook(batch, [{ sap: SAP, groceries: 0, souvenirs: 0 }])
      });
    await commercial.getByTestId('send-return').getByRole('button').click();
    await expect(commercial.getByTestId('return-preview')).toHaveCount(0);
    expect((await monthBatch(commercial)).returnTotal).toBeNull();
    // The emitter holds no `store_credit.post`: it cannot close either.
    await expect(commercial.getByTestId('close-zero')).toHaveCount(0);

    await openBatchTab(treasury);
    await expect(treasury.getByTestId('apply-payment').getByRole('button')).toBeDisabled();
    await expect(treasury.getByTestId('apply-needs-return')).toContainText('cierre la planilla sin descuentos');
    await treasury.getByTestId('close-zero').getByRole('button').click();
    const dialog = treasury.getByRole('dialog');
    await expect(dialog).toContainText('sin descuentos?');
    await expect(dialog).toContainText(money(batch.total));
    await dialog.getByRole('button', { name: 'Cancelar', exact: true }).click();
    await expect(dialog).toHaveCount(0);
    expect((await monthBatch(treasury)).status).toBe('EMITIDA');
  } finally {
    await commercial.context().close();
    await treasury.context().close();
  }
});

test("TC-SAL-056-01 RR.HH.'s return is loaded and another user applies the payment", async ({ browser }) => {
  // `tesoreria@` holds `store_credit.post` but not `.prepare`, and loading the return needs `.prepare`: `comercial@` (who emitted the
  // batch and may load its return) reads the file, and `tesoreria@` applies it. The returned workbook is built here with Node's zlib.
  const commercial = await personPage(browser, USERS.commercial);
  const treasury = await personPage(browser, USERS.treasury);
  try {
    const batch = await monthBatch(commercial);
    expect(batch.status).toBe('EMITIDA');
    const sent = batch.associates.find((associate) => associate.employeeCode === SAP)!;
    const shortBy = Math.min(SHORT_BY, sent.sentSouvenirs);
    const rows = [{ sap: SAP, groceries: sent.sentGroceries / 100, souvenirs: (sent.sentSouvenirs - shortBy) / 100 }];
    const file = (name: string, content: Buffer) => ({
      name,
      mimeType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
      buffer: content
    });

    await openBatchTab(commercial);
    // A cell with more than two decimals is said before anything is sent (the file is read in the browser).
    await commercial
      .getByTestId('return-upload')
      .locator('input[type=file]')
      .setInputFiles(file('devuelta.xlsx', returnedWorkbook(batch, [{ sap: SAP, groceries: 1500.123, souvenirs: 0 }])));
    await expect(commercial.getByTestId('return-problem').first()).toContainText(SAP);
    await expect(commercial.getByTestId('return-problem').first()).toHaveAttribute('data-reason', 'NOT_CENTS');
    await expect(commercial.getByTestId('send-return').getByRole('button')).toBeDisabled();

    // The right file: the shortfall of the associate is shown before it is sent.
    await commercial
      .getByTestId('return-upload')
      .locator('input[type=file]')
      .setInputFiles(file('devuelta.xlsx', returnedWorkbook(batch, rows)));
    await expect(commercial.getByTestId('return-problems')).toHaveCount(0);
    const line = commercial.getByTestId('return-line').filter({ hasText: SAP });
    await expect(line).toHaveAttribute('data-shortfall', String(shortBy));
    await commercial.getByTestId('send-return').getByRole('button').click();
    const returned = sent.sentGroceries + sent.sentSouvenirs - shortBy;
    await expect(commercial.getByTestId('return-loaded')).toContainText(money(returned));
    expect((await monthBatch(commercial)).returnTotal).toBe(returned);

    // The treasurer applies it: a wrong amount is said at once, the right one posts a receipt per associate.
    await openBatchTab(treasury);
    await expect(treasury.getByTestId('apply-payment').getByRole('button')).toBeEnabled();
    await treasury.getByTestId('apply-payment').getByRole('button').click();
    const dialog = treasury.getByRole('dialog');
    await expect(dialog.getByTestId('apply-returned')).toContainText(money(returned));
    await dialog.getByTestId('apply-bank').click();
    await treasury.getByRole('option', { name: /BI Monetaria principal/ }).click();
    await dialog.getByTestId('apply-reference').getByRole('textbox').fill(`PLN-E2E-${Date.now()}`);
    await dialog
      .getByTestId('apply-received')
      .getByRole('textbox')
      .fill(plain(returned + 100));
    await expect(dialog.getByTestId('apply-mismatch')).toBeVisible();
    await expect(dialog.getByTestId('confirm-apply').getByRole('button')).toBeDisabled();
    await dialog.getByTestId('apply-received').getByRole('textbox').fill(plain(returned));
    await expect(dialog.getByTestId('apply-mismatch')).toHaveCount(0);
    await dialog.getByTestId('confirm-apply').getByRole('button').click();
    await expect(dialog).toHaveCount(0);

    await expect(treasury.getByTestId('batch-status')).toHaveText('Aplicada');
    await expect(treasury.getByTestId('receipt-row')).toHaveCount(1);
    await expect(treasury.getByTestId('apply-payment')).toHaveCount(0);
    const applied = await monthBatch(treasury);
    expect(applied.status).toBe('APLICADA');
    expect(applied.received).toBe(returned);
    expect(applied.receipts.reduce((sum, receipt) => sum + receipt.amount, 0)).toBe(returned);

    // The ledger of the associate shows what was paid and what stays owed (the shortfall of the Souvenirs).
    await treasury.goto(`/ventas/descuentos-por-planilla?vista=cedula&cliente=${(await planOf(treasury)).customer.id}`);
    await expect(treasury.getByTestId('ledger-name')).toBeVisible();
    await expect(treasury.getByTestId('payment-row').first()).toBeVisible();
    await expect(treasury.getByTestId('ledger-download')).toBeVisible();
  } finally {
    await commercial.context().close();
    await treasury.context().close();
  }
});
