import { type Page, expect, test } from '@playwright/test';
import { accountByCode, headers, today } from './support/api';
import { CURRENT_YEAR, freshReference, release, reserveWhatIsLeft, ensureHintCell, setBudgetable } from './support/budgets';
import { openMenuEntry } from './support/menu';
import { confirmDialog, pick, todayGT } from './support/purchase-orders';
import { branch0101 } from './support/payroll';
import { USERS, signIn } from './support/session';
import { EXPENSE_ACCOUNT } from './support/supplier-invoices';
import { PAYING_BANK, payingBankId } from './support/supplier-payments';
import { personPage } from './support/suppliers';

// Slice 14c-2, the screens (UC-PAY-041..048, UC-PAY-060..064, BR-PAY-044, BR-PAY-047). The employee is the first active one of the
// demo company; the advance is recorded by the administrator (`advance.create`), paid by the treasurer (tesoreria@, `payment.prepare`
// and `expense_report.create`) and decided by the finance manager (finanzas@, `payment.approve`, `expense_report.approve`, both
// `.void`; BR-APR-002, BR-APR-007). An employee's advance cannot be cancelled once recorded, so the specs that pay one leave it
// where the void of its payment puts it: waiting for payment. Payments and reports are never deleted, only voided.

interface EmployeeJson {
  id: string;
  code: string;
  name: string;
}
interface AdvanceJson {
  id: string;
  number: string;
  version: number;
  status: 'PENDIENTE_PAGO' | 'PAGADO' | 'LIQUIDADO' | 'CANCELADO';
}
interface DocJson {
  id: string;
  number: string;
  version: number;
  status: string;
}

async function firstEmployee(page: Page): Promise<EmployeeJson> {
  const answer = await page.request.get('/api/v1/employees?status=ACTIVO&size=1');
  const items = ((await answer.json()) as { items: EmployeeJson[] }).items;
  if (items.length === 0) throw new Error('the demo company has no active employee');
  return items[0];
}

/** Records an advance of [amount] cents through the API as [page]'s user. */
async function recordAdvance(page: Page, amount: number): Promise<AdvanceJson> {
  const employee = await firstEmployee(page);
  const answer = await page.request.post('/api/v1/employee-advances', {
    data: {
      employeeId: employee.id,
      branchId: await branch0101(page),
      advanceDate: todayGT(),
      amount,
      purpose: 'Viáticos de la prueba e2e'
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`recording an advance answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as AdvanceJson;
}

/** Prepares (as the treasurer) and approves (as the finance manager) the payment of [advance] through the API. */
async function payAdvance(treasury: Page, finance: Page, advance: AdvanceJson): Promise<DocJson> {
  const employee = await firstEmployee(treasury);
  const prepared = await treasury.request.post('/api/v1/employee-payments', {
    data: {
      employeeId: employee.id,
      bankAccountId: await payingBankId(treasury),
      method: 'CHEQUE',
      reference: String(Date.now()).slice(-9),
      paymentDate: todayGT(),
      advanceIds: [advance.id]
    },
    headers: await headers(treasury, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (prepared.status() !== 201) throw new Error(`preparing a payment answered ${prepared.status()}: ${await prepared.text()}`);
  const payment = (await prepared.json()) as DocJson;
  return act(finance, 'employee-payments', payment, 'approve');
}

async function act(page: Page, path: string, doc: DocJson, action: 'approve' | 'reject' | 'void'): Promise<DocJson> {
  const answer = await page.request.post(`/api/v1/${path}/${doc.id}/${action}`, {
    ...(action === 'approve' ? {} : { data: { reason: 'Limpieza de la prueba e2e' } }),
    headers: await headers(page, { 'If-Match': `"${doc.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} of ${doc.number} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as DocJson;
}

async function current(page: Page, path: string, id: string): Promise<DocJson> {
  return (await (await page.request.get(`/api/v1/${path}/${id}`)).json()) as DocJson;
}

/** Leaves the payment closed as [finance]: a pending one rejected, a posted one voided. */
async function closePayment(finance: Page, id: string | null): Promise<void> {
  if (!id) return;
  const payment = await current(finance, 'employee-payments', id);
  if (payment.status === 'PENDIENTE_APROBACION') await act(finance, 'employee-payments', payment, 'reject');
  else if (payment.status === 'CONTABILIZADO') await act(finance, 'employee-payments', payment, 'void');
}

/** Leaves the report closed as [finance]: a pending one rejected, a posted one voided. */
async function closeReport(finance: Page, id: string | null): Promise<void> {
  if (!id) return;
  const report = await current(finance, 'expense-reports', id);
  if (report.status === 'PENDIENTE_APROBACION') await act(finance, 'expense-reports', report, 'reject');
  else if (report.status === 'CONTABILIZADO') await act(finance, 'expense-reports', report, 'void');
}

const idOf = (page: Page): string => page.url().split('?')[0].split('/').pop()!;

test.describe('UC-PAY-047 Record an employee advance', () => {
  test('TC-PAY-047-02 record an advance on screen and open its page', async ({ page }) => {
    await signIn(page, USERS.admin);
    const employee = await firstEmployee(page);
    await openMenuEntry(page, 'employee-advances');
    await expect(page.getByRole('heading', { name: 'Anticipos a empleados', level: 1 })).toBeVisible();
    await page.getByTestId('new-employee-advance').click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByRole('heading', { name: 'Nuevo anticipo a empleado' })).toBeVisible();
    await pick(page, dialog, 'Empleado', employee.name);
    await pick(page, dialog, 'Sucursal', 'ASTRA Zona 12');
    await dialog.getByTestId('employee-advance-amount').getByRole('textbox').fill('150.00');
    await dialog.getByTestId('employee-advance-purpose').getByRole('textbox').fill('Viáticos a Escuintla (e2e)');
    await dialog.getByTestId('employee-advance-save').click();

    await expect(page).toHaveURL(/\/compras\/anticipos-empleados\/[0-9a-f-]{36}$/);
    await expect(page.getByTestId('employee-advance-status')).toHaveText('Pendiente de pago');
    await expect(page.getByTestId('employee-advance-data')).toContainText('Q 150.00');
    await expect(page.getByTestId('pay-employee-advance')).toBeVisible();
    await expect(page.getByTestId('settle-employee-advance')).toHaveCount(0);
  });
});

test.describe('UC-PAY-060 Prepare a payment of employee advances', () => {
  test('TC-PAY-060-02 prepare the payment on screen and have another person approve it', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    const finance = await personPage(browser, USERS.finance);
    let paymentId: string | null = null;
    try {
      const advance = await recordAdvance(admin, 25_000);
      await page.goto(`/compras/anticipos-empleados/${advance.id}`);
      await page.getByTestId('pay-employee-advance').click();
      await expect(page).toHaveURL(/\/compras\/pagos-empleados\/nuevo\?anticipo=/);
      await expect(page.getByTestId('advance-amount')).toHaveText('Q 250.00');
      // The option reads "<name> · <bank> <number>" (the form's picker), so it is found by the account's name.
      await page.getByTestId('employee-payment-bank').locator('mat-form-field').click();
      await page.getByRole('option').filter({ hasText: PAYING_BANK }).first().click();
      await expect(page.getByRole('listbox')).toHaveCount(0);
      await page.getByTestId('employee-payment-reference').getByRole('textbox').fill(String(Date.now()).slice(-9));
      await page.getByTestId('employee-payment-save').click();

      await expect(page).toHaveURL(/\/compras\/pagos-empleados\/[0-9a-f-]{36}$/);
      paymentId = idOf(page);
      await expect(page.getByTestId('employee-payment-status')).toHaveText('Pendiente de aprobación');
      await expect(page.getByTestId('no-entry')).toBeVisible();

      // The finance manager approves it on screen (UC-PAY-062): the page then shows its entry.
      const approver = await finance.context().newPage();
      await approver.goto(`/compras/pagos-empleados/${paymentId}`);
      await approver.getByTestId('approve').click();
      await confirmDialog(approver, 'Aprobar');
      await expect(approver.getByTestId('employee-payment-status')).toHaveText('Contabilizado');
      await expect(approver.getByTestId('entry-link')).toBeVisible();
      await approver.close();

      await page.goto(`/compras/anticipos-empleados/${advance.id}`);
      await expect(page.getByTestId('employee-advance-status')).toHaveText('Pagado');
      await expect(page.getByTestId('settle-employee-advance')).toBeVisible();
    } finally {
      await closePayment(finance, paymentId);
    }
  });

  test('TC-PAY-063-02 reject a pending payment on screen with a reason', async ({ page, browser }) => {
    await signIn(page, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    const treasury = await personPage(browser, USERS.treasury);
    let paymentId: string | null = null;
    try {
      const advance = await recordAdvance(admin, 12_000);
      const employee = await firstEmployee(admin);
      const prepared = await treasury.request.post('/api/v1/employee-payments', {
        data: {
          employeeId: employee.id,
          bankAccountId: await payingBankId(treasury),
          method: 'CHEQUE',
          reference: String(Date.now()).slice(-9),
          paymentDate: todayGT(),
          advanceIds: [advance.id]
        },
        headers: await headers(treasury, { 'Idempotency-Key': crypto.randomUUID() })
      });
      const payment = (await prepared.json()) as DocJson;
      paymentId = payment.id;
      await page.goto(`/compras/pagos-empleados/${payment.id}`);
      await page.getByTestId('reject').click();
      await confirmDialog(page, 'Rechazar', 'Cheque con datos errados (e2e).');
      await expect(page.getByTestId('employee-payment-status')).toHaveText('Rechazado');
      await expect(page.getByTestId('employee-payment-actions')).toHaveCount(0);
    } finally {
      await closePayment(page, paymentId);
    }
  });
});

test.describe('UC-PAY-043 Submit the expense report of an employee advance', () => {
  test('TC-PAY-043-03 settle an advance on screen, approve and void the report', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    const finance = await personPage(browser, USERS.finance);
    let paymentId: string | null = null;
    let reportId: string | null = null;
    try {
      const advance = await recordAdvance(admin, 20_000);
      paymentId = (await payAdvance(page, finance, advance)).id;
      const account = await accountByCode(page, EXPENSE_ACCOUNT, 'EXPENSE');

      await page.goto(`/compras/anticipos-empleados/${advance.id}`);
      await expect(page.getByTestId('employee-advance-status')).toHaveText('Pagado');
      await page.getByTestId('settle-employee-advance').click();
      await expect(page).toHaveURL(/\/compras\/liquidaciones\/nueva\?anticipo=/);
      await expect(page.getByTestId('advance-balance')).toHaveText('Q 200.00');
      const receipt = page.getByTestId('receipt-0');
      await receipt.getByTestId('receipt-description').getByRole('textbox').fill('Almuerzo del equipo (e2e)');
      await receipt.getByTestId('receipt-document-ref').getByRole('textbox').fill('REC-E2E-1');
      await pick(page, receipt, 'Cuenta de gasto', account.code);
      await pick(page, receipt, 'Sucursal', 'ASTRA Zona 12');
      await receipt.getByTestId('receipt-amount').getByRole('textbox').fill('120.00');
      // The receipts leave Q 80.00 of the advance unspent: the form says so.
      await expect(page.getByTestId('left-open')).toBeVisible();
      await receipt.getByTestId('receipt-amount').getByRole('textbox').fill('200.00');
      await expect(page.getByTestId('summary-left')).toHaveText('Q 0.00');
      await page.getByTestId('expense-report-save').click();

      await expect(page).toHaveURL(/\/compras\/liquidaciones\/[0-9a-f-]{36}$/);
      reportId = idOf(page);
      await expect(page.getByTestId('expense-report-status')).toHaveText('Pendiente de aprobación');
      await expect(page.getByTestId('expense-report-lines')).toContainText('Almuerzo del equipo (e2e)');
      // Its submitter cannot decide it (BR-APR-002): the treasurer holds no approval at all, so nothing is offered.
      await expect(page.getByTestId('approve')).toHaveCount(0);

      // The finance manager approves it on screen (UC-PAY-044), and then voids it (UC-PAY-046).
      const decider = await finance.context().newPage();
      await decider.goto(`/compras/liquidaciones/${reportId}`);
      await decider.getByTestId('approve').click();
      await confirmDialog(decider, 'Aprobar');
      await expect(decider.getByTestId('expense-report-status')).toHaveText('Contabilizada');
      await expect(decider.getByTestId('entry-link')).toBeVisible();
      await decider.goto(`/compras/anticipos-empleados/${advance.id}`);
      await expect(decider.getByTestId('employee-advance-status')).toHaveText('Liquidado');
      await decider.goto(`/compras/liquidaciones/${reportId}`);
      await decider.getByTestId('void-expense-report').click();
      await confirmDialog(decider, 'Anular', 'Comprobantes registrados por error (e2e).');
      await expect(decider.getByTestId('expense-report-status')).toHaveText('Anulada');
      await expect(decider.getByTestId('voided-report')).toContainText('Comprobantes registrados por error (e2e).');
      await decider.close();
    } finally {
      await closeReport(finance, reportId);
      await closePayment(finance, paymentId);
    }
  });
});

test.describe('UC-PAY-045 Reject the expense report of an employee advance', () => {
  test('TC-PAY-045-02 reject a pending report on screen with a reason', async ({ page, browser }) => {
    await signIn(page, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    const treasury = await personPage(browser, USERS.treasury);
    let paymentId: string | null = null;
    let reportId: string | null = null;
    try {
      const advance = await recordAdvance(admin, 9_000);
      paymentId = (await payAdvance(treasury, page, advance)).id;
      const account = await accountByCode(treasury, EXPENSE_ACCOUNT, 'EXPENSE');
      const answer = await treasury.request.post('/api/v1/expense-reports', {
        data: {
          advanceId: advance.id,
          reportDate: todayGT(),
          lines: [
            {
              description: 'Peaje (e2e)',
              documentRef: 'REC-E2E-2',
              documentDate: todayGT(),
              accountId: account.id,
              branchId: await branch0101(treasury),
              amount: 9_000
            }
          ]
        },
        headers: await headers(treasury, { 'Idempotency-Key': crypto.randomUUID() })
      });
      expect(answer.status()).toBe(201);
      const report = (await answer.json()) as DocJson;
      reportId = report.id;

      await page.goto('/compras/liquidaciones');
      // A user who approves lands on the reports waiting for it.
      await expect(page.getByTestId('expense-reports').locator(`tr[data-number="${report.number}"]`)).toBeVisible();
      await page.goto(`/compras/liquidaciones/${report.id}`);
      await page.getByTestId('reject').click();
      await confirmDialog(page, 'Rechazar', 'El comprobante es ilegible (e2e).');
      await expect(page.getByTestId('expense-report-status')).toHaveText('Rechazada');
      await expect(page.getByTestId('rejection')).toContainText('El comprobante es ilegible (e2e).');
    } finally {
      await closeReport(page, reportId);
      await closePayment(page, paymentId);
    }
  });
});

test.describe('V270 T-BUD B3 The budget hint on an expense report', () => {
  // Several people sign in and the cell is read through the API besides the screen: more than the default 30 s.
  test.setTimeout(90_000);
  test.beforeAll(async ({ browser }) => {
    await setBudgetable(browser, true);
    await ensureHintCell(browser, CURRENT_YEAR);
  });
  test.afterAll(async ({ browser }) => {
    await setBudgetable(browser, false);
  });

  test('TC-PAY-043-08 a receipt that overdraws the cell shows the warning on the form and the report still saves', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    const finance = await personPage(browser, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    let paymentId: string | null = null;
    let reportId: string | null = null;
    let reservationId: string | null = null;
    try {
      // An advance's report is capped by the advance (Q200.00), so the cell is emptied first with a reservation of what it has left:
      // any receipt then goes past it.
      reservationId =
        (await reserveWhatIsLeft(accountant, CURRENT_YEAR, Number(today().slice(5, 7)), freshReference('E2E-HINT-INF')))?.id ?? null;
      const advance = await recordAdvance(admin, 20_000);
      paymentId = (await payAdvance(page, finance, advance)).id;
      const account = await accountByCode(page, EXPENSE_ACCOUNT, 'EXPENSE');

      await page.goto(`/compras/liquidaciones/nueva?anticipo=${advance.id}`);
      const receipt = page.getByTestId('receipt-0');
      await receipt.getByTestId('receipt-description').getByRole('textbox').fill('Almuerzo que sobregira (e2e)');
      await receipt.getByTestId('receipt-document-ref').getByRole('textbox').fill('REC-E2E-HINT');
      await pick(page, receipt, 'Cuenta de gasto', account.code);
      await pick(page, receipt, 'Sucursal', 'ASTRA Zona 12');
      await receipt.getByTestId('receipt-amount').getByRole('textbox').fill('200.00');
      await expect(receipt.getByTestId('budget-hint')).toHaveAttribute('data-warning', 'OVERDRAWN');
      await expect(receipt.getByTestId('budget-warning')).toContainText('Superaría el disponible del presupuesto');

      // BR-REP-034: the warning refuses nothing; the pending report shows the hint again on its page.
      await page.getByTestId('expense-report-save').click();
      await expect(page).toHaveURL(/\/compras\/liquidaciones\/[0-9a-f-]{36}$/);
      reportId = idOf(page);
      await expect(page.getByTestId('expense-report-status')).toHaveText('Pendiente de aprobación');
      await expect(page.getByTestId('expense-report-lines').getByTestId('budget-hint')).toHaveAttribute('data-warning', 'OVERDRAWN');
    } finally {
      await closeReport(finance, reportId);
      await closePayment(finance, paymentId);
      await release(accountant, reservationId);
    }
  });
});
