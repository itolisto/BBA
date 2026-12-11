import { type Browser, type Locator, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { choose } from './support/inventory';
import { openMenuEntry } from './support/menu';
import { SUPPLIER, branchId, confirmDialog, pick, supplierId, todayGT } from './support/purchase-orders';
import { importLines, lineReference, resetStatements } from './support/reconciliation';
import { USERS, signIn } from './support/session';
import { EXPENSE_ACCOUNT, freshDte, voidInvoice } from './support/supplier-invoices';
import { PAYING_BANK, actOnPayment, finishPayments, freshReference, payingBankId } from './support/supplier-payments';
import { personPage } from './support/suppliers';

// Slice 14c-1 stage d. The advances are the seeded supplier "Distribuidora La Económica"'s (no ISR withheld, bank details verified),
// of the branch "ASTRA Zona 12", recorded by the accountant (contador@, `advance.create`), paid by the treasurer (tesoreria@,
// `payment.prepare`) and approved by the finance manager (finanzas@, `payment.approve`, BR-APR-002). The treasurer records the
// refunds (`advance_refund.create`), the finance manager voids them (`advance_refund.void`; never the recorder, BR-APR-007) and cancels
// the advances (`advance.cancel`). An open advance makes every later invoice of the supplier ask whether it applies it (UC-PAY-003
// E24), so `finally` always leaves each advance cancelled: its refunds voided, then the invoices that apply it, then its payment.

interface AdvanceJson {
  id: string;
  number: string;
  version: number;
  status: 'PENDIENTE_PAGO' | 'PAGADO' | 'LIQUIDADO' | 'CANCELADO';
  amount: number;
  balance: number;
  payments?: { id: string; number: string; status: string }[] | null;
  invoices?: { id: string; number: string; status: string }[] | null;
  refunds?: { id: string; number: string; status: string }[] | null;
}

interface RefundJson {
  id: string;
  number: string;
  version: number;
  status: 'CONTABILIZADO' | 'ANULADO';
}

/** Cents as the screens write them (`1,120.00`). */
const money = (cents: number): string =>
  `${Math.trunc(cents / 100).toLocaleString('en-US')}.${String(Math.abs(cents) % 100).padStart(2, '0')}`;

/** Records an advance to the seeded supplier through the API as [page]'s user (the accountant), dated today. */
async function createAdvance(page: Page, amount: number): Promise<AdvanceJson> {
  const answer = await page.request.post('/api/v1/advances', {
    data: {
      kind: 'PROVEEDOR',
      supplierId: await supplierId(page),
      branchId: await branchId(page),
      advanceDate: todayGT(),
      amount,
      purpose: 'Anticipo de la prueba e2e'
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`recording an advance answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as AdvanceJson;
}

async function advanceOf(page: Page, id: string): Promise<AdvanceJson> {
  return (await (await page.request.get(`/api/v1/advances/${id}`)).json()) as AdvanceJson;
}

/** Pays [advance] whole: a transfer with its `ANTICIPO` line prepared by [treasury] and approved by [finance]. */
async function payAdvance(treasury: Page, finance: Page, advance: AdvanceJson): Promise<string> {
  const answer = await treasury.request.post('/api/v1/supplier-payments', {
    data: {
      supplierId: await supplierId(treasury),
      bankAccountId: await payingBankId(treasury),
      method: 'TRANSFERENCIA',
      reference: freshReference(),
      paymentDate: todayGT(),
      lines: [{ kind: 'ANTICIPO', advanceId: advance.id, amount: advance.amount }]
    },
    headers: await headers(treasury, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`paying an advance answered ${answer.status()}: ${await answer.text()}`);
  const payment = (await answer.json()) as { id: string };
  await actOnPayment(finance, payment.id, 'approve');
  return payment.id;
}

/** Records a refund of [amount] by hand into the paying bank account as [treasury] (UC-PAY-033). */
async function refundAdvance(treasury: Page, advance: AdvanceJson, amount: number): Promise<RefundJson> {
  const answer = await treasury.request.post('/api/v1/advance-refunds', {
    data: {
      advanceId: advance.id,
      bankAccountId: await payingBankId(treasury),
      refundDate: todayGT(),
      amount,
      reference: lineReference('DEP-E2E-')
    },
    headers: await headers(treasury, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`refunding answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as RefundJson;
}

/**
 * Leaves the advance cancelled, as the finance manager: its live refunds voided, the invoices that apply it voided, its payment
 * rejected or voided (the advance is pending payment again, BR-PAY-045), then the advance cancelled (UC-PAY-040).
 */
async function finishAdvances(finance: Page, ids: readonly (string | null)[]): Promise<void> {
  for (const id of ids) {
    if (!id) continue;
    let advance = await advanceOf(finance, id);
    for (const refund of advance.refunds ?? []) {
      if (refund.status !== 'CONTABILIZADO') continue;
      const current = (await (await finance.request.get(`/api/v1/advance-refunds/${refund.id}`)).json()) as RefundJson;
      const voided = await finance.request.post(`/api/v1/advance-refunds/${refund.id}/void`, {
        data: { reason: 'Limpieza de la prueba e2e' },
        headers: await headers(finance, { 'If-Match': `"${current.version}"` })
      });
      if (!voided.ok()) throw new Error(`voiding ${refund.number} answered ${voided.status()}: ${await voided.text()}`);
    }
    for (const invoice of advance.invoices ?? []) await voidInvoice(finance, invoice.id);
    await finishPayments(
      finance,
      (advance.payments ?? []).map((payment) => payment.id)
    );
    advance = await advanceOf(finance, id);
    if (advance.status !== 'PENDIENTE_PAGO') continue;
    const cancelled = await finance.request.post(`/api/v1/advances/${id}/cancel`, {
      data: { reason: 'Limpieza de la prueba e2e' },
      headers: await headers(finance, { 'If-Match': `"${advance.version}"` })
    });
    if (!cancelled.ok()) throw new Error(`cancelling ${advance.number} answered ${cancelled.status()}: ${await cancelled.text()}`);
  }
}

/** The people of an advance, each on a page of their own; the accountant is the test's own `page`. */
async function people(page: Page, browser: Browser) {
  await signIn(page, USERS.contador);
  return { treasury: await personPage(browser, USERS.treasury), finance: await personPage(browser, USERS.finance) };
}

/** Picks the option of a `bba-select` whose text holds [text] (the option's whole name carries amounts and dates). */
async function chooseHolding(page: Page, select: Locator, text: string): Promise<void> {
  await select.locator('mat-form-field').click();
  await page
    .getByRole('option', { name: new RegExp(text) })
    .first()
    .click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
}

const status = (page: Page) => page.getByTestId('advance-status');

test.describe('UC-PAY-029 Record an advance', () => {
  test('TC-PAY-029-05 record an advance on screen and find it on "Anticipos"', async ({ page, browser }) => {
    const { finance } = await people(page, browser);
    let id: string | null = null;
    try {
      await openMenuEntry(page, 'advances');
      await expect(page.getByRole('heading', { name: 'Anticipos', level: 1 })).toBeVisible();
      await page.getByTestId('new-advance').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: 'Nuevo anticipo' })).toBeVisible();
      await pick(page, dialog, 'Proveedor', SUPPLIER);
      await pick(page, dialog, 'Sucursal', 'ASTRA Zona 12');
      await dialog.getByTestId('advance-amount').getByRole('textbox').fill('1500.00');
      await dialog.getByTestId('advance-purpose').getByRole('textbox').fill('Anticipo para insumos de limpieza (e2e)');
      await dialog.getByTestId('advance-save').click();

      await expect(page.getByText(/Anticipo ANT-\d{4}-\d{6} registrado\./)).toBeVisible();
      await expect(page).toHaveURL(/\/compras\/anticipos\/[0-9a-f-]{36}$/);
      id = page.url().split('/').pop()!;
      const advance = await advanceOf(page, id);
      await expect(page.getByRole('heading', { level: 1 })).toHaveText(advance.number);
      await expect(status(page)).toHaveText('Pendiente de pago');
      await expect(page.getByTestId('pending-note')).toBeVisible();
      await expect(page.getByTestId('advance-amount')).toHaveText('Q 1,500.00');
      await expect(page.getByTestId('advance-balance')).toHaveText('Q 0.00');
      await expect(page.getByTestId('no-payments')).toBeVisible();

      // The list, the newest first by date, shows it with its status.
      await page.goto('/compras/anticipos');
      const row = page.getByTestId('advances').locator(`tr[data-number="${advance.number}"]`);
      await expect(row.getByTestId('advance-status')).toHaveText('Pendiente de pago');
      await expect(row.getByTestId('advance-amount')).toHaveText('1,500.00');
    } finally {
      await finishAdvances(finance, [id]);
    }
  });
});

test.describe('UC-PAY-040 Cancel an advance', () => {
  test('TC-PAY-040-03 cancel an advance not yet paid on screen', async ({ page, browser }) => {
    await signIn(page, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    let id: string | null = null;
    try {
      const advance = await createAdvance(accountant, 90_000);
      id = advance.id;
      await page.goto(`/compras/anticipos/${advance.id}`);
      await expect(status(page)).toHaveText('Pendiente de pago');
      // The finance manager neither pays (no `payment.prepare`) nor refunds an advance not paid.
      await expect(page.getByTestId('pay-advance')).toHaveCount(0);
      await expect(page.getByTestId('refund-advance')).toHaveCount(0);
      await page.getByTestId('cancel-advance').click();
      await confirmDialog(page, 'Cancelar anticipo', 'El proveedor ya no entregará la mercadería (e2e).');

      await expect(page.getByText(`Anticipo ${advance.number} cancelado.`)).toBeVisible();
      await expect(status(page)).toHaveText('Cancelado');
      await expect(page.getByTestId('cancelled-note')).toContainText('El proveedor ya no entregará la mercadería (e2e).');
      await expect(page.getByTestId('cancel-advance')).toHaveCount(0);
    } finally {
      await finishAdvances(page, [id]);
    }
  });
});

test.describe('UC-PAY-008 Prepare a supplier payment: an advance line', () => {
  test('TC-PAY-008-26 pay an advance whole from its page on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    let id: string | null = null;
    let paymentId: string | null = null;
    try {
      const advance = await createAdvance(page, 150_000);
      id = advance.id;
      await treasury.goto(`/compras/anticipos/${advance.id}`);
      await treasury.getByTestId('pay-advance').click();
      await expect(treasury).toHaveURL(new RegExp(`/compras/pagos/nuevo\\?proveedor=[0-9a-f-]{36}&anticipo=${advance.id}`));

      // The advance is chosen, paid whole: nothing applied to invoices, the whole amount to the bank.
      const chosen = treasury.getByTestId('payment-advances').locator(`li[data-advance="${advance.number}"]`).getByRole('checkbox');
      await expect(chosen).toBeChecked();
      await expect(treasury.getByTestId('form-applied')).toHaveText('Q 0.00');
      await expect(treasury.getByTestId('form-advances')).toHaveText('Q 1,500.00');
      await expect(treasury.getByTestId('form-bank-amount')).toHaveText('Q 1,500.00');
      await choose(treasury, treasury.getByTestId('payment-bank'), await bankOption(treasury));
      await treasury.getByTestId('payment-reference').getByRole('textbox').fill(freshReference());
      await treasury.getByTestId('send-payment').click();
      await expect(treasury.getByRole('dialog')).toContainText('Q 1,500.00 en anticipos');
      await confirmDialog(treasury, 'Enviar a aprobación');
      await expect(treasury).toHaveURL(/\/compras\/pagos\/[0-9a-f-]{36}$/);
      paymentId = treasury.url().split('/').pop()!;
      const number = (await treasury.getByRole('heading', { level: 1 }).textContent())!.trim();
      // The payment's page: nothing applied to invoices, the advance's line linked to it, the whole amount to the bank.
      await expect(treasury.getByTestId('payment-total')).toHaveText('Q 0.00');
      await expect(treasury.getByTestId('payment-advances')).toHaveText('Q 1,500.00');
      await expect(treasury.getByTestId('payment-net')).toHaveText('Q 1,500.00');
      const advanceLine = treasury.getByTestId('payment-lines').locator(`tr[data-advance="${advance.number}"]`);
      await expect(advanceLine.getByTestId('advance-number')).toContainText(advance.number);
      await expect(advanceLine.getByTestId('line-amount')).toHaveText('1,500.00');
      await expect(treasury.getByTestId('lines-total')).toHaveText('Q 1,500.00');
      await actOnPayment(finance, paymentId, 'approve');

      // The list's "Neto al banco" is the advance's amount; the advance is paid, its balance whole, and names its payment.
      await treasury.goto('/compras/pagos');
      await expect(treasury.locator(`tr[data-number="${number}"]`).getByTestId('payment-bank-amount')).toContainText('1,500.00');
      await treasury.goto(`/compras/anticipos/${advance.id}`);
      await expect(status(treasury)).toHaveText('Pagado');
      await expect(treasury.getByTestId('advance-balance')).toHaveText('Q 1,500.00');
      await expect(treasury.getByTestId('advance-payments').locator(`tr[data-number="${number}"]`)).toHaveCount(1);
      await expect(treasury.getByTestId('pay-advance')).toHaveCount(0);
      await expect(treasury.getByTestId('refund-advance')).toBeVisible();
    } finally {
      if (paymentId) await finishPayments(finance, [paymentId]);
      await finishAdvances(finance, [id]);
    }
  });
});

test.describe('UC-PAY-003 Record a supplier invoice: the advance it applies', () => {
  test("TC-PAY-003-65 an invoice applies the supplier's open advance on screen", async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    let id: string | null = null;
    try {
      const advance = await createAdvance(page, 150_000);
      id = advance.id;
      await payAdvance(treasury, finance, advance);

      await page.goto('/compras/facturas/nueva');
      await expect(page.getByTestId('form-lines')).toBeVisible();
      await pick(page, page, 'Proveedor', SUPPLIER);
      // The supplier has an open advance: the panel asks, nothing chosen (E24).
      const panel = page.getByTestId('advance-panel');
      await expect(panel).toContainText(advance.number);
      await page.getByTestId('dte-series').getByRole('textbox').fill('A');
      await page.getByTestId('dte-number').getByRole('textbox').fill(freshDte());
      await pick(page, page, 'Sucursal', 'ASTRA Zona 12');
      const line = page.getByTestId('form-lines').locator('tr[data-line="1"]');
      await choose(page, line.getByTestId('line-kind'), 'Gasto o servicio');
      await line.getByTestId('line-description').getByRole('textbox').fill('Insumos contra anticipo (e2e)');
      await pick(page, line, 'Cuenta', EXPENSE_ACCOUNT);
      await line.getByTestId('line-quantity').getByRole('textbox').fill('1');
      await line.getByTestId('line-price').getByRole('textbox').fill('1120.00');
      await panel.getByRole('radio', { name: new RegExp(`Aplicar anticipo ${advance.number}`) }).click();
      await expect(panel.getByTestId('advance-applied')).toContainText(`Se aplican Q 1,120.00 del anticipo ${advance.number}`);
      // The preview credits the advance's account for the whole total: nothing is left to the payables.
      const preview = page.getByTestId('entry-preview').locator('tbody tr');
      await expect(preview.last()).toContainText('1,120.00');
      await expect(page.getByTestId('entry-preview')).not.toContainText('211010101');

      await page.getByTestId('post-invoice').click();
      await expect(page.getByRole('dialog')).toContainText(`Aplica Q 1,120.00 del anticipo ${advance.number}`);
      await confirmDialog(page, 'Contabilizar');
      await expect(page).toHaveURL(/\/compras\/facturas\/[0-9a-f-]{36}$/);
      // The invoice owes nothing: the advance paid it, and its page says which.
      await expect(page.getByTestId('invoice-balance')).toHaveText('Q 0.00');
      await expect(page.getByTestId('invoice-advance')).toContainText(`${advance.number} · Q 1,120.00`);

      // The advance shows the invoice and keeps the rest.
      await page.goto(`/compras/anticipos/${advance.id}`);
      await expect(page.getByTestId('advance-applied')).toHaveText('Q 1,120.00');
      await expect(page.getByTestId('advance-balance')).toHaveText('Q 380.00');
      await expect(page.getByTestId('advance-invoices').locator('tr[data-number]')).toHaveCount(1);
    } finally {
      await finishAdvances(finance, [id]);
    }
  });

  test('TC-PAY-003-66 an invoice independent of the open advance on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    let id: string | null = null;
    let invoiceId: string | null = null;
    try {
      const advance = await createAdvance(page, 150_000);
      id = advance.id;
      await payAdvance(treasury, finance, advance);

      await page.goto('/compras/facturas/nueva');
      await expect(page.getByTestId('form-lines')).toBeVisible();
      await pick(page, page, 'Proveedor', SUPPLIER);
      const panel = page.getByTestId('advance-panel');
      await expect(panel).toContainText(advance.number);
      await page.getByTestId('dte-series').getByRole('textbox').fill('A');
      await page.getByTestId('dte-number').getByRole('textbox').fill(freshDte());
      await pick(page, page, 'Sucursal', 'ASTRA Zona 12');
      const line = page.getByTestId('form-lines').locator('tr[data-line="1"]');
      await choose(page, line.getByTestId('line-kind'), 'Gasto o servicio');
      await line.getByTestId('line-description').getByRole('textbox').fill('Servicio ajeno al anticipo (e2e)');
      await pick(page, line, 'Cuenta', EXPENSE_ACCOUNT);
      await line.getByTestId('line-quantity').getByRole('textbox').fill('1');
      await line.getByTestId('line-price').getByRole('textbox').fill('560.00');
      // Nothing chosen: the form asks before it posts (E24).
      await page.getByTestId('post-invoice').click();
      await expect(page.getByText('Elija si la factura aplica un anticipo o es independiente de ellos.')).toBeVisible();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await panel.getByRole('radio', { name: /Independiente del anticipo/ }).click();
      // The whole total goes to the payables, as with no advance.
      await expect(page.getByTestId('entry-preview')).toContainText('211010101');
      await page.getByTestId('post-invoice').click();
      await confirmDialog(page, 'Contabilizar');
      await expect(page).toHaveURL(/\/compras\/facturas\/[0-9a-f-]{36}$/);
      invoiceId = page.url().split('/').pop()!;
      await expect(page.getByTestId('invoice-balance')).toHaveText('Q 560.00');
      await expect(page.getByTestId('invoice-advance')).toHaveText('Independiente del anticipo del proveedor');

      // The advance keeps its whole balance and names no invoice.
      await page.goto(`/compras/anticipos/${advance.id}`);
      await expect(page.getByTestId('advance-balance')).toHaveText('Q 1,500.00');
      await expect(page.getByTestId('no-invoices')).toBeVisible();
    } finally {
      await voidInvoice(finance, invoiceId);
      await finishAdvances(finance, [id]);
    }
  });
});

test.describe('UC-PAY-033 Record an advance refund', () => {
  test('TC-PAY-033-08 a refund by hand from the advance on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const reference = lineReference('DEP-E2E-');
    let id: string | null = null;
    try {
      const advance = await createAdvance(page, 150_000);
      id = advance.id;
      await payAdvance(treasury, finance, advance);

      await treasury.goto(`/compras/anticipos/${advance.id}`);
      await treasury.getByTestId('refund-advance').click();
      const dialog = treasury.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: `Registrar reintegro del anticipo ${advance.number}` })).toBeVisible();
      // The amount proposed is the balance; the supplier gives back part of it.
      await expect(dialog.getByTestId('refund-amount').getByRole('textbox')).toHaveValue('1,500.00');
      await choose(treasury, dialog.getByTestId('refund-bank'), await bankOption(treasury));
      await dialog.getByTestId('refund-amount').getByRole('textbox').fill('400.00');
      await dialog.getByTestId('refund-reference').getByRole('textbox').fill(reference);
      await dialog.getByTestId('refund-save').click();

      await expect(treasury.getByText(/Reintegro RAN-\d{4}-\d{6} registrado\./)).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(treasury.getByTestId('advance-refunded')).toHaveText('Q 400.00');
      await expect(treasury.getByTestId('advance-balance')).toHaveText('Q 1,100.00');
      const row = treasury.getByTestId('advance-refunds').locator('tr[data-number]');
      await expect(row).toHaveCount(1);

      // The list's tab "Reintegros" finds it by its reference; its page shows the voucher, which the treasurer cannot void.
      await treasury.goto(`/compras/anticipos?vista=reintegros&q=${reference}`);
      const listed = treasury.getByTestId('refunds').locator('tbody tr[data-number]');
      await expect(listed).toHaveCount(1);
      await expect(listed.getByTestId('refund-amount')).toContainText('400.00');
      await listed.getByTestId('refund-link').click();
      await expect(treasury.getByTestId('refund-status')).toHaveText('Contabilizado');
      await expect(treasury.getByTestId('refund-data')).toContainText(reference);
      await expect(treasury.getByTestId('void-refund')).toHaveCount(0);
    } finally {
      await finishAdvances(finance, [id]);
    }
  });

  test("TC-PAY-033-09 a refund from the bank's credit line, matched with it on screen", async ({ page, browser }) => {
    // UC-PAY-033 A1: the supplier's deposit is a line above zero on BAC's statement of the month (the reconciliation's account,
    // support/reconciliation.ts); the treasurer records the refund from it, matched at once.
    const { treasury, finance } = await people(page, browser);
    const reference = lineReference('REI');
    let id: string | null = null;
    await resetStatements(browser);
    try {
      const advance = await createAdvance(page, 150_000);
      id = advance.id;
      await payAdvance(treasury, finance, advance);
      const statement = await importLines(treasury, [{ amount: 60_000, reference, description: 'DEPOSITO REINTEGRO ANTICIPO' }]);
      await treasury.goto(`/tesoreria/conciliacion/${statement.id}`);
      const line = treasury.locator(`[data-testid="line"][data-reference="${reference}"]`);
      await line.getByTestId('refund-from-line').click();
      const dialog = treasury.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: 'Registrar reintegro de anticipo' })).toBeVisible();
      await chooseHolding(treasury, dialog.getByTestId('line-refund-advance'), advance.number);
      await expect(dialog.getByTestId('line-refund-balance')).toContainText('devuelve Q 600.00 de un saldo de Q 1,500.00');
      await expect(dialog.getByTestId('line-refund-reference').getByRole('textbox')).toHaveValue(reference);
      await dialog.getByTestId('save-line-refund').click();

      await expect(
        treasury.getByText(/Reintegro RAN-\d{4}-\d{6} registrado y conciliado con la línea; partida IN-\d{4}-\d{6}\./)
      ).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(line).toHaveCount(0);
      await treasury.getByTestId('tab-conciliadas').click();
      await expect(treasury.locator(`[data-testid="match-line"][data-reference="${reference}"]`)).toHaveCount(1);

      const after = await advanceOf(treasury, advance.id);
      expect(after.balance).toBe(90_000);
    } finally {
      // The statement first (its match removed), then the refund, the payment and the advance.
      // Each runs even when the other fails: an advance left open would make the supplier's later invoices ask (E24).
      try {
        await resetStatements(browser);
      } finally {
        await finishAdvances(finance, [id]);
      }
    }
  });
});

test.describe('UC-PAY-034 Void an advance refund', () => {
  test('TC-PAY-034-03 another person voids a refund on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    let id: string | null = null;
    try {
      const advance = await createAdvance(page, 150_000);
      id = advance.id;
      await payAdvance(treasury, finance, advance);
      const refund = await refundAdvance(treasury, advance, 50_000);

      await finance.goto(`/compras/anticipos/reintegros/${refund.id}`);
      await expect(finance.getByRole('heading', { level: 1, name: new RegExp(`Comprobante de reintegro ${refund.number}`) })).toBeVisible();
      await expect(finance.getByTestId('refund-status')).toHaveText('Contabilizado');
      await finance.getByTestId('void-refund').click();
      await confirmDialog(finance, 'Anular reintegro', 'El depósito fue rechazado por el banco (e2e).');

      await expect(finance.getByText(`Reintegro ${refund.number} anulado.`)).toBeVisible();
      await expect(finance.getByTestId('refund-status')).toHaveText('Anulado');
      await expect(finance.getByTestId('voided-note')).toContainText('El depósito fue rechazado por el banco (e2e).');
      await expect(finance.getByTestId('void-refund')).toHaveCount(0);
      // The balance is the advance's again.
      expect((await advanceOf(finance, advance.id)).balance).toBe(150_000);
    } finally {
      await finishAdvances(finance, [id]);
    }
  });
});

/** The paying bank account's option as the selects write it ("BI Monetaria principal · Banco Industrial 000-123456-7"). */
async function bankOption(page: Page): Promise<string> {
  const answer = await page.request.get(`/api/v1/bank-accounts/${await payingBankId(page)}`);
  if (!answer.ok()) return PAYING_BANK;
  const bank = (await answer.json()) as { name: string; bankName: string; accountNumber: string };
  return `${bank.name} · ${bank.bankName} ${bank.accountNumber}`;
}
