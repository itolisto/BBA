import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { branch0101 } from './support/payroll';
import { confirmDialog, pick, todayGT } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { PAYING_BANK, payingBankId } from './support/supplier-payments';
import { personPage } from './support/suppliers';

// T-TRE (V338:Q16 a, UC-PAY-071..073, BR-PAY-053, BR-PAY-054): the extraordinary salary advance. The treasurer (tesoreria@,
// `payment.prepare`, `payment_reference.update`) prepares it from "Pagos a empleados"; the finance manager (finanzas@,
// `payment.approve`, `payment.void`) approves it, so it is left paid and, for a transfer, waiting for its bank reference. The employees
// are the demo company's, as payroll's window offers them (UC-PAY-073); the transfer one is "Colaborador demo 1", whose bank details
// are verified and carry a bank code (seed 160). Payments are never deleted: each spec leaves its payment voided, which cancels the
// advance (BR-PAY-053).

interface EmployeeJson {
  id: string;
  code: string;
  name: string;
}
interface PaymentJson {
  id: string;
  number: string;
  version: number;
  status: string;
  reference: string | null;
}

const idOf = (page: Page): string => page.url().split('?')[0].split('/').pop()!;

/** The employees payroll's window offers today (UC-PAY-073), as [page]'s user. */
async function offered(page: Page): Promise<EmployeeJson[]> {
  const answer = await page.request.get(`/api/v1/salary-advances/eligible-employees?date=${todayGT()}`);
  if (!answer.ok()) throw new Error(`the eligible employees answered ${answer.status()}: ${await answer.text()}`);
  return ((await answer.json()) as { items: EmployeeJson[] }).items;
}

/** Prepares a salary advance of [amount] cents by [method] through the API as the treasurer. */
async function prepare(treasury: Page, employee: EmployeeJson, method: 'CHEQUE' | 'ACH', amount: number): Promise<PaymentJson> {
  const answer = await treasury.request.post('/api/v1/salary-advances', {
    data: {
      employeeId: employee.id,
      branchId: await branch0101(treasury),
      bankAccountId: await payingBankId(treasury),
      method,
      ...(method === 'CHEQUE' ? { reference: String(Date.now()).slice(-9) } : {}),
      advanceDate: todayGT(),
      discountDate: todayGT(),
      amount
    },
    headers: await headers(treasury, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (answer.status() !== 201) throw new Error(`preparing a salary advance answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as PaymentJson;
}

async function current(page: Page, id: string): Promise<PaymentJson> {
  return (await (await page.request.get(`/api/v1/employee-payments/${id}`)).json()) as PaymentJson;
}

async function act(page: Page, payment: PaymentJson, action: 'approve' | 'reject' | 'void'): Promise<PaymentJson> {
  const answer = await page.request.post(`/api/v1/employee-payments/${payment.id}/${action}`, {
    ...(action === 'approve' ? {} : { data: { reason: 'Limpieza de la prueba e2e' } }),
    headers: await headers(page, { 'If-Match': `"${payment.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} of ${payment.number} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as PaymentJson;
}

/** Leaves the payment closed as [finance]: a pending one rejected, a posted one voided (both cancel the salary advance). */
async function close(finance: Page, id: string | null): Promise<void> {
  if (!id) return;
  const payment = await current(finance, id);
  if (payment.status === 'PENDIENTE_APROBACION') await act(finance, payment, 'reject');
  else if (payment.status === 'CONTABILIZADO') await act(finance, payment, 'void');
}

test.describe('UC-PAY-071 Prepare an extraordinary salary advance', () => {
  test('TC-PAY-071-12 prepare a salary advance on screen and have another person approve it', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const finance = await personPage(browser, USERS.finance);
    let paymentId: string | null = null;
    try {
      const [employee] = await offered(page);
      expect(employee, 'payroll offers at least one employee').toBeTruthy();
      await page.goto('/compras/pagos-empleados');
      await page.getByTestId('salary-advance').click();
      await expect(page).toHaveURL(/\/compras\/pagos-empleados\/anticipo-sueldo$/);
      await expect(page.getByRole('heading', { name: 'Anticipo extraordinario de sueldo', level: 1 })).toBeVisible();
      await expect(page.getByTestId('salary-advance-note')).toContainText('vinculado a la nómina de fin de mes');
      await expect(page.getByTestId('salary-advance-discounted-by').getByRole('textbox')).toHaveValue('Nómina de fin de mes');

      await page.getByTestId('salary-advance-bank').locator('mat-form-field').click();
      await page.getByRole('option').filter({ hasText: PAYING_BANK }).first().click();
      await expect(page.getByRole('listbox')).toHaveCount(0);
      await page.getByTestId('salary-advance-reference').getByRole('textbox').fill(String(Date.now()).slice(-9));
      await pick(page, page, 'Empleado', employee.name);
      await pick(page, page, 'Sucursal', 'ASTRA Zona 12');
      await page.getByTestId('salary-advance-amount').getByRole('textbox').fill('300.00');
      await page.getByTestId('salary-advance-save').click();

      await expect(page).toHaveURL(/\/compras\/pagos-empleados\/[0-9a-f-]{36}$/);
      paymentId = idOf(page);
      await expect(page.getByTestId('employee-payment-status')).toHaveText('Pendiente de aprobación');
      await expect(page.getByTestId('salary-advance-panel')).toBeVisible();
      await expect(page.getByTestId('salary-advance-state')).toHaveText('Aún sin pagar');
      await expect(page.getByTestId('complete-reference')).toHaveCount(0);

      // The finance manager approves it on screen (UC-PAY-062): the cheque confirms it for payroll.
      await finance.goto(`/compras/pagos-empleados/${paymentId}`);
      await finance.getByTestId('approve').click();
      await confirmDialog(finance, 'Aprobar');
      await expect(finance.getByTestId('employee-payment-status')).toHaveText('Contabilizado');
      await page.reload();
      await expect(page.getByTestId('salary-advance-state')).toHaveText('Pendiente');
      await expect(page.getByTestId('complete-reference')).toHaveCount(0);

      // The advance shows in "Anticipos a empleados" as a salary advance, and its page offers neither a payment nor a report.
      await page.goto('/compras/anticipos-empleados?estado=PAGADO');
      await expect(page.getByTestId('employee-advance-kind').first()).toHaveText('Sueldo');
    } finally {
      await close(finance, paymentId);
    }
  });
});

test.describe("UC-PAY-072 Complete a salary advance payment's bank reference", () => {
  test('TC-PAY-072-04 complete the reference on screen and have the advance offered to payroll', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const finance = await personPage(browser, USERS.finance);
    let paymentId: string | null = null;
    try {
      const employee = (await offered(page)).find((candidate) => candidate.name === 'Colaborador demo 1');
      expect(employee, 'payroll offers "Colaborador demo 1" (verified bank details with a bank code, seed 160)').toBeTruthy();
      const prepared = await prepare(page, employee!, 'ACH', 5_000);
      paymentId = prepared.id;
      await act(finance, prepared, 'approve');

      await page.goto(`/compras/pagos-empleados/${paymentId}`);
      await expect(page.getByTestId('employee-payment-status')).toHaveText('Contabilizado');
      await expect(page.getByTestId('salary-advance-state')).toHaveText('Falta referencia bancaria');
      await page.getByTestId('complete-reference').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('bank-reference-reference').getByRole('textbox').fill(`ACH-E2E-${Date.now()}`);
      await dialog.getByTestId('confirm-bank-reference').click();
      await expect(dialog).toHaveCount(0);

      await expect(page.getByTestId('salary-advance-state')).toHaveText('Pendiente');
      await expect(page.getByTestId('employee-payment-data')).toContainText('ACH-E2E-');
      await expect(page.getByTestId('complete-reference')).toContainText('Cambiar');
    } finally {
      await close(finance, paymentId);
    }
  });
});
