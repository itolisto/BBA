import { type Browser, type Page, expect, test } from '@playwright/test';
import { choose } from './support/inventory';
import {
  ISR_SUPPLIER,
  actOnSat,
  currentMonth,
  currentMonthText,
  finishIsr,
  isrSupplierId,
  prepareSat,
  recordIsrInvoice,
  satIdOf,
  satOf,
  todayText,
  withheld,
  withholdingOf
} from './support/isr';
import { confirmDialog } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { PAYING_BANK, payingBankId, paymentByReference } from './support/supplier-payments';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

// Slice 14a. The withholding is the ISR the seeded supplier "Rivera y Asociados, Contadores" (withheld at payment, fiscal profile
// verified) has taken off an invoice of Q11,200.00: Q500.00, pending to SAT. The accountant (contador@) records the invoice, the
// treasurer (tesoreria@) prepares its payment and the payments to SAT, the finance manager (finanzas@) approves, rejects and voids
// them; the administrator prepares the one whose approval its own preparer is barred from (BR-APR-002). In `finally` a payment to
// SAT is rejected or voided (its withholdings are pending again), then the supplier payment is voided and the invoice (`finishIsr`).

const status = (page: Page) => page.getByTestId('sat-status');

/** The people of the payments' approval, each on a page of their own, and the accountant, who is the test's own `page`. */
async function people(page: Page, browser: Browser) {
  await signIn(page, USERS.contador);
  return { treasury: await personPage(browser, USERS.treasury), finance: await personPage(browser, USERS.finance) };
}

/** The paying bank account's option as the selects write it ("BI Monetaria principal · Banco Industrial 000-123456-7"). */
async function bankOption(page: Page): Promise<string> {
  const answer = await page.request.get(`/api/v1/bank-accounts/${await payingBankId(page)}`);
  const bank = (await answer.json()) as { name: string; bankName: string; accountNumber: string };
  return `${bank.name} · ${bank.bankName} ${bank.accountNumber}`;
}

test.describe('UC-PAY-016 List the ISR withholdings', () => {
  test('TC-PAY-016-01 withholdings and KPIs on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const ids = { invoices: [] as string[], payments: [] as string[] };
    try {
      const posted = await withheld(page, treasury, finance);
      ids.invoices.push(posted.invoice.id);
      ids.payments.push(posted.payment.id);

      await openMenuEntry(page, 'isr-withholdings');
      await expect(page.getByRole('heading', { name: 'Retenciones ISR', level: 1 })).toBeVisible();
      await expect(page.getByTestId('kpi-pending')).toContainText('Pendiente por enterar');
      await expect(page.getByTestId('kpi-pending')).toContainText(/Q [\d,]+\.\d\d/);
      await expect(page.getByTestId('kpi-overdue')).toContainText('Vencidas');

      const row = page.getByTestId('isr-withholdings').locator(`tbody tr[data-payment="${posted.payment.number}"]`);
      await expect(row).toHaveCount(1);
      await expect(row).toContainText(ISR_SUPPLIER);
      await expect(row.getByTestId('withholding-amount')).toContainText('500.00');
      await expect(row.getByTestId('withholding-due')).toContainText(/\d{2}\/\d{2}\/\d{4}/);
      await expect(row.getByTestId('withholding-status')).toHaveText('Pendiente por enterar');
      await expect(page.getByTestId('pending-months').locator(`[data-month="${currentMonth()}"]`)).toHaveCount(1);
      // The accountant records certificates but does not prepare payments: no "Pagar a SAT".
      await expect(row.getByTestId('register-certificate')).toHaveCount(1);
      await expect(page.getByTestId('pay-month')).toHaveCount(0);

      // The treasurer, who prepares payments, has "Pagar a SAT" on the month.
      await treasury.goto('/compras/retenciones-isr');
      await expect(
        treasury.getByTestId('pending-months').locator(`[data-month="${currentMonth()}"]`).getByTestId('pay-month')
      ).toBeVisible();

      // The auditor reads the table: no "Pagar a SAT", no certificate.
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto(`/compras/retenciones-isr?q=${posted.payment.number}`);
      await expect(auditor.getByTestId('isr-withholdings').locator(`tbody tr[data-payment="${posted.payment.number}"]`)).toHaveCount(1);
      await expect(auditor.getByTestId('pay-month')).toHaveCount(0);
      await expect(auditor.getByTestId('register-certificate')).toHaveCount(0);
      await auditor.context().close();
    } finally {
      await finishIsr(finance, ids);
    }
  });
});

test.describe('UC-PAY-017 Record a withholding certificate', () => {
  test('TC-PAY-017-01 register on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const ids = { invoices: [] as string[], payments: [] as string[] };
    try {
      const posted = await withheld(page, treasury, finance);
      ids.invoices.push(posted.invoice.id);
      ids.payments.push(posted.payment.id);
      const certificate = `CERT-E2E-${Date.now()}`;

      await page.goto(`/compras/retenciones-isr?q=${posted.payment.number}`);
      const row = page.getByTestId('isr-withholdings').locator(`tbody tr[data-payment="${posted.payment.number}"]`);
      await row.getByTestId('register-certificate').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('certificate-subject')).toContainText(ISR_SUPPLIER);
      await dialog.getByTestId('certificate-number').getByRole('textbox').fill(certificate);
      await dialog.getByTestId('certificate-date').getByRole('textbox').fill(todayText());
      await dialog.getByTestId('confirm-certificate').click();
      await expect(dialog).toHaveCount(0);

      // The row shows the number, and so does the list the API answers.
      await expect(row.getByTestId('withholding-certificate')).toContainText(certificate);
      await expect(row.getByTestId('register-certificate')).toContainText('Cambiar constancia');
      expect((await withholdingOf(finance, posted.payment.number)).certificateNumber).toBe(certificate);
    } finally {
      await finishIsr(finance, ids);
    }
  });
});

test.describe('UC-PAY-018 List payments to SAT', () => {
  test('TC-PAY-018-01 list on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const ids = { invoices: [] as string[], payments: [] as string[], sat: [] as string[] };
    try {
      const posted = await withheld(page, treasury, finance);
      ids.invoices.push(posted.invoice.id);
      ids.payments.push(posted.payment.id);
      const sat = await prepareSat(treasury);
      ids.sat.push(sat.id);

      // The finance manager approves payments, so the list opens on "Por aprobar" with the payment.
      await openMenuEntry(finance, 'sat-payments');
      await expect(finance.getByRole('heading', { name: 'Pagos a SAT', level: 1 })).toBeVisible();
      await expect(finance.getByTestId('status-chips').getByRole('button', { name: 'Por aprobar' })).toHaveAttribute(
        'aria-pressed',
        'true'
      );
      const row = finance.getByTestId('sat-payments').locator(`tbody tr[data-number="${sat.number}"]`);
      await expect(row).toHaveCount(1);
      await expect(row.getByTestId('sat-total')).toHaveText('500.00');
      await expect(row.getByTestId('sat-lines')).toHaveText('Retenciones ISR: 1');
      await expect(row.getByTestId('sat-status')).toHaveText('Pendiente de aprobación');
      await expect(row).toContainText(currentMonthText());

      await row.getByTestId('sat-link').click();
      await expect(finance).toHaveURL(new RegExp(`/compras/pagos-sat/${sat.id}$`));
      await expect(finance.getByRole('heading', { name: sat.number, level: 1 })).toBeVisible();

      // The auditor reads the payments to SAT but may not prepare one.
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto(`/compras/pagos-sat?q=${sat.number}`);
      await expect(auditor.getByTestId('sat-payments').locator(`tbody tr[data-number="${sat.number}"]`)).toHaveCount(1);
      await expect(auditor.getByTestId('new-sat-payment')).toHaveCount(0);
      await auditor.context().close();
    } finally {
      await finishIsr(finance, ids);
    }
  });
});

test.describe('UC-PAY-019 See a payment to SAT', () => {
  test('TC-PAY-019-01 the page on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const admin = await personPage(browser, USERS.admin);
    const ids = { invoices: [] as string[], payments: [] as string[], sat: [] as string[] };
    try {
      const posted = await withheld(page, treasury, finance);
      ids.invoices.push(posted.invoice.id);
      ids.payments.push(posted.payment.id);
      // The administrator holds every permission: prepares it, and is barred from deciding it (BR-APR-002).
      const sat = await prepareSat(admin);
      ids.sat.push(sat.id);

      await finance.goto(`/compras/pagos-sat/${sat.id}`);
      await expect(finance.getByRole('heading', { name: sat.number, level: 1 })).toBeVisible();
      await expect(status(finance)).toHaveText('Pendiente de aprobación');
      await expect(finance.getByTestId('sat-data')).toContainText(PAYING_BANK);
      await expect(finance.getByTestId('sat-data')).toContainText('BancaSAT');
      await expect(finance.getByTestId('sat-total')).toHaveText('Q 500.00');
      const line = finance.getByTestId('sat-lines').locator(`tr[data-invoice="${posted.invoice.number}"]`);
      await expect(line).toContainText(ISR_SUPPLIER);
      await expect(line.getByTestId('line-amount')).toHaveText('500.00');
      await expect(finance.getByTestId('no-entry')).toBeVisible();
      await expect(finance.getByTestId('approve').getByRole('button')).toBeEnabled();
      await expect(finance.getByTestId('reject').getByRole('button')).toBeEnabled();

      // The preparer sees them disabled, with the reason.
      await admin.goto(`/compras/pagos-sat/${sat.id}`);
      await expect(admin.getByTestId('approve').getByRole('button')).toBeDisabled();
      await expect(admin.getByTestId('reject').getByRole('button')).toBeDisabled();
      await expect(admin.getByTestId('barred')).toContainText('Usted preparó este pago.');
    } finally {
      await finishIsr(finance, ids);
      await admin.context().close();
    }
  });
});

test.describe('UC-PAY-020 Prepare a payment to SAT', () => {
  test('TC-PAY-020-01 prepare on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const ids = { invoices: [] as string[], payments: [] as string[], sat: [] as (string | null)[] };
    try {
      const posted = await withheld(page, treasury, finance);
      ids.invoices.push(posted.invoice.id);
      ids.payments.push(posted.payment.id);

      await treasury.goto('/compras/retenciones-isr');
      await treasury.getByTestId('pending-months').locator(`[data-month="${currentMonth()}"]`).getByTestId('pay-month').click();
      await expect(treasury).toHaveURL(new RegExp(`/compras/pagos-sat/nuevo\\?mes=${currentMonth()}`));
      await expect(treasury.getByTestId('sat-month').getByRole('combobox')).toContainText(currentMonthText());
      await expect(treasury.getByTestId('sat-withholdings').locator(`tr[data-invoice="${posted.invoice.number}"]`)).toHaveCount(1);
      await expect(treasury.getByTestId('form-total')).toHaveText('Q 500.00');
      await choose(treasury, treasury.getByTestId('sat-bank'), await bankOption(treasury));
      await treasury.getByTestId('send-sat-payment').click();
      await confirmDialog(treasury, 'Enviar a aprobación');

      await expect(treasury.getByText('El pago a SAT se envió a aprobación.')).toBeVisible();
      await expect(treasury).toHaveURL(/\/compras\/pagos-sat\/[0-9a-f-]{36}$/);
      ids.sat.push(satIdOf(treasury.url()));
      await expect(status(treasury)).toHaveText('Pendiente de aprobación');
      await expect(treasury.getByTestId('sat-total')).toHaveText('Q 500.00');

      // The withholding is "En pago a SAT" and names the payment.
      await treasury.goto(`/compras/retenciones-isr?q=${posted.payment.number}`);
      const row = treasury.getByTestId('isr-withholdings').locator(`tbody tr[data-payment="${posted.payment.number}"]`);
      await expect(row.getByTestId('withholding-status')).toHaveText('En pago a SAT');
      await expect(row.getByTestId('sat-link')).toBeVisible();
    } finally {
      await finishIsr(finance, ids);
    }
  });
});

test.describe('UC-PAY-021 Approve a payment to SAT', () => {
  test('TC-PAY-021-01 approve on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const ids = { invoices: [] as string[], payments: [] as string[], sat: [] as string[] };
    try {
      const posted = await withheld(page, treasury, finance);
      ids.invoices.push(posted.invoice.id);
      ids.payments.push(posted.payment.id);
      const sat = await prepareSat(treasury);
      ids.sat.push(sat.id);

      await finance.goto(`/compras/pagos-sat/${sat.id}`);
      await finance.getByTestId('approve').click();
      await confirmDialog(finance, 'Aprobar');
      await expect(finance.getByText(/Se aprobó y contabilizó el pago PSA-\d{4}-\d{6}/)).toBeVisible();
      await expect(status(finance)).toHaveText('Contabilizado');
      await expect(finance.getByTestId('entry-link')).toBeVisible();
      expect((await satOf(finance, sat.id)).entry).not.toBeNull();

      // The withholding is "Pagada a SAT".
      await finance.goto(`/compras/retenciones-isr?q=${posted.payment.number}`);
      const row = finance.getByTestId('isr-withholdings').locator(`tbody tr[data-payment="${posted.payment.number}"]`);
      await expect(row.getByTestId('withholding-status')).toHaveText('Pagada a SAT');
    } finally {
      await finishIsr(finance, ids);
    }
  });
});

test.describe('UC-PAY-022 Reject a payment to SAT', () => {
  test('TC-PAY-022-01 reject on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const ids = { invoices: [] as string[], payments: [] as string[], sat: [] as string[] };
    try {
      const posted = await withheld(page, treasury, finance);
      ids.invoices.push(posted.invoice.id);
      ids.payments.push(posted.payment.id);
      const sat = await prepareSat(treasury);
      ids.sat.push(sat.id);

      await finance.goto(`/compras/pagos-sat/${sat.id}`);
      await finance.getByTestId('reject').click();
      await confirmDialog(finance, 'Rechazar', 'El monto no corresponde al mes');
      await expect(finance.getByText('Se rechazó el pago a SAT.')).toBeVisible();
      await expect(status(finance)).toHaveText('Rechazado');
      await expect(finance.getByTestId('rejection')).toContainText('El monto no corresponde al mes');

      // The withholding is pending to SAT again.
      await finance.goto(`/compras/retenciones-isr?q=${posted.payment.number}`);
      const row = finance.getByTestId('isr-withholdings').locator(`tbody tr[data-payment="${posted.payment.number}"]`);
      await expect(row.getByTestId('withholding-status')).toHaveText('Pendiente por enterar');
    } finally {
      await finishIsr(finance, ids);
    }
  });
});

test.describe('UC-PAY-023 Void a payment to SAT', () => {
  test('TC-PAY-023-01 void on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const ids = { invoices: [] as string[], payments: [] as string[], sat: [] as string[] };
    try {
      const posted = await withheld(page, treasury, finance);
      ids.invoices.push(posted.invoice.id);
      ids.payments.push(posted.payment.id);
      const sat = await prepareSat(treasury);
      ids.sat.push(sat.id);
      await actOnSat(finance, sat.id, 'approve');

      // The treasurer prepared it and may not void it; the finance manager may.
      await treasury.goto(`/compras/pagos-sat/${sat.id}`);
      await expect(treasury.getByTestId('void-payment')).toHaveCount(0);
      await finance.goto(`/compras/pagos-sat/${sat.id}`);
      await expect(status(finance)).toHaveText('Contabilizado');
      await finance.getByTestId('void-payment').click();
      await confirmDialog(finance, 'Anular', 'Pago equivocado de la prueba');
      await expect(finance.getByText('Se anuló el pago a SAT.')).toBeVisible();
      await expect(status(finance)).toHaveText('Anulado');
      await expect(finance.getByTestId('voided-note')).toContainText('Pago equivocado de la prueba');
      await expect(finance.getByTestId('reversal-link')).toBeVisible();

      await finance.goto(`/compras/retenciones-isr?q=${posted.payment.number}`);
      const row = finance.getByTestId('isr-withholdings').locator(`tbody tr[data-payment="${posted.payment.number}"]`);
      await expect(row.getByTestId('withholding-status')).toHaveText('Pendiente por enterar');
    } finally {
      await finishIsr(finance, ids);
    }
  });
});

test.describe('UC-PAY-024 Complete the BancaSAT reference', () => {
  test('TC-PAY-024-01 complete on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const ids = { invoices: [] as string[], payments: [] as string[], sat: [] as string[] };
    try {
      const posted = await withheld(page, treasury, finance);
      ids.invoices.push(posted.invoice.id);
      ids.payments.push(posted.payment.id);
      const sat = await prepareSat(treasury);
      ids.sat.push(sat.id);
      await actOnSat(finance, sat.id, 'approve');
      const reference = `BS-E2E-${Date.now()}`;

      await treasury.goto(`/compras/pagos-sat/${sat.id}`);
      await expect(treasury.getByTestId('no-reference')).toBeVisible();
      await treasury.getByTestId('complete-reference').click();
      await confirmDialog(treasury, 'Guardar referencia', reference);
      await expect(treasury.getByText(`Se guardó la referencia ${reference}.`)).toBeVisible();
      await expect(treasury.getByTestId('sat-data')).toContainText(reference);
      await expect(treasury.getByTestId('no-reference')).toHaveCount(0);

      // The same action now changes it.
      await expect(treasury.getByTestId('complete-reference')).toContainText('Cambiar referencia');
      await treasury.getByTestId('complete-reference').click();
      await expect(treasury.getByRole('dialog')).toContainText('Cambiar la referencia de BancaSAT');
      await treasury.getByRole('dialog').getByRole('button', { name: 'Cancelar' }).click();
    } finally {
      await finishIsr(finance, ids);
    }
  });
});

test.describe('UC-PAY-008 Prepare a supplier payment (ISR)', () => {
  test('TC-PAY-008-21 the ISR on the payment form on screen', async ({ page, browser }) => {
    const { treasury, finance } = await people(page, browser);
    const ids = { invoices: [] as string[], payments: [] as (string | null)[] };
    const reference = String(Date.now());
    try {
      const invoice = await recordIsrInvoice(page);
      ids.invoices.push(invoice.id);
      await treasury.goto(`/compras/pagos/nuevo?proveedor=${await isrSupplierId(treasury)}`);
      const row = treasury.getByTestId('payment-invoices').locator(`tr[data-invoice="${invoice.number}"]`);

      // An invoice with ISR is paid whole: its amount is locked and "Pagar saldo" fills it, with the suggested ISR.
      await expect(row.getByTestId('line-locked')).toBeVisible();
      await expect(row.getByTestId('line-isr-suggested')).toHaveText('500.00');
      await row.getByTestId('pay-balance').click();
      await expect(treasury.getByTestId('form-total')).toHaveText('Q 11,200.00');
      await expect(treasury.getByTestId('form-isr')).toHaveText('Q 500.00');
      await expect(treasury.getByTestId('form-net')).toHaveText('Q 10,700.00');

      // A different amount asks for its reason; without it the payment is not sent.
      await row.getByTestId('line-isr').getByRole('textbox').fill('400.00');
      await expect(treasury.getByTestId('form-isr')).toHaveText('Q 400.00');
      await expect(treasury.getByTestId('form-net')).toHaveText('Q 10,800.00');
      await choose(treasury, treasury.getByTestId('payment-method'), 'Cheque');
      await choose(treasury, treasury.getByTestId('payment-bank'), await bankOption(treasury));
      await treasury.getByTestId('payment-reference').getByRole('textbox').fill(reference);
      await treasury.getByTestId('send-payment').click();
      await expect(row.getByTestId('line-isr-reason')).toBeVisible();
      await expect(treasury.getByRole('dialog')).toHaveCount(0);
      await row.getByTestId('line-isr-reason').getByRole('textbox').fill('Constancia de exención parcial');
      await treasury.getByTestId('send-payment').click();
      await expect(treasury.getByRole('dialog')).toContainText('neto al banco Q 10,800.00');
      await confirmDialog(treasury, 'Enviar a aprobación');

      // The payment's page: the line's ISR with "Ajustado" and its reason, and the net.
      await expect(treasury.getByTestId('payment-status')).toHaveText('Pendiente de aprobación');
      const prepared = await paymentByReference(finance, reference);
      ids.payments.push(prepared?.id ?? null);
      const line = treasury.getByTestId('payment-lines').locator(`tr[data-invoice="${invoice.number}"]`);
      await expect(line.getByTestId('line-isr-suggested')).toHaveText('500.00');
      await expect(line.getByTestId('line-isr')).toContainText('400.00');
      await expect(line.getByTestId('line-adjusted')).toHaveText('Ajustado');
      await expect(line.getByTestId('line-isr-reason')).toHaveText('Constancia de exención parcial');
      await expect(treasury.getByTestId('payment-net')).toHaveText('Q 10,800.00');
    } finally {
      await finishIsr(finance, ids);
    }
  });
});
