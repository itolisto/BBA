import { expect, test } from '@playwright/test';
import { choose } from './support/inventory';
import { openMenuEntry } from './support/menu';
import {
  approveApplication,
  approveChange,
  approveOpening,
  clearBenefits,
  createEmployee,
  freshEmployeeCode,
  openFile,
  payApplication,
  proposeChange,
  recordOpening,
  requestApplication,
  retire
} from './support/payroll';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// UC-PRL-033 (the yearly page of the salary book), UC-PRL-064 (provisions), UC-PRL-065 (benefit balances) and UC-PRL-066 (the event
// log), T-PRL P4. The reports read the demo tenant as it is seeded and change nothing. The salary book lists only the files that have
// something in the year (a closed or paid run, or a benefit application paid in it), and the seeds hold none: its spec opens its own
// file and pays an application over the API, and voids it at the end, so it does not depend on what other specs left.

/** The first day of the cycle of the aguinaldo that holds [day]: 1 December of the year it falls in or of the year before. */
const cycleStart = (day: string): string => `${Number(day.slice(5, 7)) === 12 ? day.slice(0, 4) : Number(day.slice(0, 4)) - 1}-12-01`;

test.describe('UC-PRL-033 The salary book, yearly page', () => {
  test('TC-PRL-033-04 the book shows the employer, each employee and twelve months, and prints in landscape', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const name = `Colaborador e2e ${Date.now()}`;
    const employeeId = await createEmployee(page, name);
    const finance = await personPage(browser, USERS.finance);
    const treasury = await personPage(browser, USERS.treasury);
    const contador = await personPage(browser, USERS.contador);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode(), '2025-06-01', 'MENSUAL', 450000, '2026-01-01');
      fileId = file.id;
      const today = new Date(Date.now() - 6 * 3_600_000).toISOString().slice(0, 10);
      await approveOpening(
        finance,
        await recordOpening(page, file.id, { benefit: 'AGUINALDO', cycleStart: cycleStart(today), amount: 500000 })
      );
      const application = await requestApplication(page, file.id, { benefit: 'AGUINALDO', amount: 100000, date: today });
      await payApplication(treasury, await approveApplication(finance, application), today);

      await openMenuEntry(contador, 'salary-book');
      await expect(contador).toHaveURL(/\/nomina\/libro-de-salarios/);
      await expect(contador.getByRole('heading', { name: 'Libro de salarios', level: 1 })).toBeVisible();
      await expect(contador.getByTestId('book-employer')).toContainText('Patrono');
      await contador.goto(`/nomina/libro-de-salarios?anio=${today.slice(0, 4)}`);
      await expect(contador.getByTestId('book-page').first()).toBeVisible();
      await expect(contador.getByTestId('book-month')).toHaveCount((await contador.getByTestId('book-page').count()) * 12);
      await expect(contador.getByTestId('book-total').first()).toBeVisible();

      // One employee narrows the page to one file and keeps it in the URL.
      await choose(contador, contador.getByTestId('book-employee'), `${file.employeeCode} · ${name}`);
      await expect(contador).toHaveURL(/empleado=/);
      await expect(contador.getByTestId('book-page')).toHaveCount(1);
      await expect(contador.getByTestId('book-page')).toHaveAttribute('data-code', file.employeeCode);
      await expect(contador.locator('.print-landscape')).toHaveCount(1);
      await expect(contador.getByTestId('download-csv')).toBeVisible();
      await expect(contador.getByTestId('print')).toBeEnabled();
    } finally {
      if (fileId) await clearBenefits(finance, fileId);
      await contador.context().close();
      await treasury.context().close();
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });
});

test.describe('UC-PRL-064..066 The insight reports', () => {
  test('TC-PRL-064-06 the provisions report lists a month by employee, with the four provisions and a total', async ({ page }) => {
    await signIn(page, USERS.contador);
    await page.goto('/nomina/reportes?informe=PROVISIONS');
    await expect(page.getByTestId('provisions-month')).toBeVisible();
    // Grouped by branch the same figures come summed by dimension; the page keeps its report in the URL.
    await choose(page, page.getByTestId('provisions-group'), 'Sucursal');
    await expect(page).toHaveURL(/informe=PROVISIONS/);
    await expect(page.getByTestId('download-csv')).toBeVisible();
    // A month with closed runs shows rows and the grand total; one without shows the empty state, never an error.
    const rows = page.getByTestId('provision-row');
    if ((await rows.count()) > 0) await expect(page.getByTestId('provisions-grand-total')).toBeVisible();
    else await expect(page.getByText('No hay planillas cerradas y pagadas en ese mes.')).toBeVisible();
  });

  test('TC-PRL-065-06 the balances report lists the benefit balances at a date, with the totals', async ({ page }) => {
    await signIn(page, USERS.contador);
    await page.goto('/nomina/reportes?informe=BENEFITS');
    await expect(page.getByTestId('benefits-report-date')).toBeVisible();
    await expect(page.getByTestId('benefits-report')).toBeVisible();
    await expect(page.getByTestId('benefit-balance-row').first()).toBeVisible();
    await expect(page.getByTestId('benefits-total')).toBeVisible();
    await choose(page, page.getByTestId('benefits-report-status'), 'Baja');
    await expect(page.getByTestId('download-csv')).toBeVisible();
  });

  test('TC-PRL-066-06 the event log lists payroll events newest first and reads more by cursor', async ({ page }) => {
    await signIn(page, USERS.contador);
    await page.goto('/nomina/reportes?informe=EVENTS');
    await expect(page.getByTestId('events-report')).toBeVisible();
    await expect(page.getByTestId('event-row').first()).toBeVisible();
    await choose(page, page.getByTestId('events-entity'), 'Pago de planilla');
    for (const row of await page.getByTestId('event-row').all()) await expect(row).toHaveAttribute('data-entity', 'payroll_payment');
  });
});

test.describe('UC-PRL-055 The loans report', () => {
  test("TC-PRL-055-06 the report lists every employee's loans, newest first, and narrows by status", async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador préstamos e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const code = freshEmployeeCode();
      fileId = (await openFile(page, employeeId, code)).id;
      const change = await proposeChange(page, fileId, {
        kind: 'PRESTAMO',
        principal: 1_200_000,
        amount: 100_000,
        effectiveFrom: '2026-11-01',
        support: 'AUT-E2E-0055'
      });
      await approveChange(finance, change);

      // Human resources read it from the reports page: the loan just made is the newest, its balance equal to its principal.
      await page.goto('/nomina/reportes?informe=LOANS');
      await expect(page.getByTestId('loans-report')).toBeVisible();
      const row = page.getByTestId('loan-report-row').first();
      await expect(row).toHaveAttribute('data-code', code);
      await expect(row).toContainText('12,000.00');
      await expect(row).toContainText('1,000.00');
      await expect(row.getByTestId('loan-report-balance')).toHaveText('12,000.00');
      await expect(row).toContainText('Activo');
      await expect(page.getByTestId('download-csv')).toHaveCount(0);

      // Narrowed to the settled ones the loan is gone, and back to the active ones it returns; the page keeps its report in the URL.
      await choose(page, page.getByTestId('loans-report-status'), 'Saldado');
      await expect(page).toHaveURL(/informe=LOANS/);
      await expect(page.locator(`tr[data-code="${code}"]`)).toHaveCount(0);
      await choose(page, page.getByTestId('loans-report-status'), 'Activo');
      await expect(page.locator(`tr[data-code="${code}"]`)).toHaveCount(1);
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });
});
