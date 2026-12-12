import { type Locator, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { createEmployee, freshEmployeeCode, openFile, retire } from './support/payroll';
import { choose } from './support/inventory';
import { confirmDialog } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 20d: the payroll run (UC-PRL-017..025; BR-PRL-030..032). Each spec opens a monthly period of its own month (a month no
// other spec or seed uses), validates it as the operations head over the API, and puts back what can be put back: a draft is
// discarded, an approved run is voided by a person who is not its preparer, its employee's file is terminated. The run's three
// people are three users (RRHH prepares, OPE_JEF validates, FIN_GER approves and voids). These specs are written to the use cases'
// test cases and are run at the wave's end with the stack (lane D did not run them).

interface PeriodJson {
  id: string;
  version: number;
  noveltyStatus?: string;
}

// Months after the employees' hire (2026-06-01) that no other spec or seed opens as a monthly period (attendance uses 2026-07 and
// 2026-08): each spec its own, because a validated period stays validated.
const DISCARD_MONTH = '2026-09';
const APPROVAL_MONTH = '2026-10';
// The month that closes the aguinaldo's year (30 November): no other spec or seed opens it.
const BENEFIT_MONTH = '2026-11';
const monthLabel = (month: string): string =>
  new Intl.DateTimeFormat('es-GT', { month: 'long' }).format(new Date(Number(month.slice(0, 4)), Number(month.slice(5)) - 1, 1));

/**
 * Picks a month in "Período" and a kind in "Tipo": both are `bba-select`s since slice 20h (the dialog lists only the validated periods
 * its kind takes), whose options read "Mes · septiembre 2026". The period's option is matched by its month and year.
 */
async function choosePeriod(page: Page, dialog: Locator, month: string): Promise<void> {
  await dialog.getByTestId('run-period').locator('mat-form-field').click();
  await page.getByRole('option', { name: new RegExp(`${monthLabel(month)} ${month.slice(0, 4)}`) }).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
}

async function openPeriod(page: Page, month: string): Promise<PeriodJson> {
  const answer = await page.request.post('/api/v1/payroll/periods', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { kind: 'MES', month }
  });
  if (answer.status() !== 201 && answer.status() !== 200) throw new Error(`period answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as PeriodJson;
}

async function validate(page: Page, periodId: string): Promise<void> {
  const read = (await (await page.request.get(`/api/v1/payroll/periods/${periodId}/attendance`)).json()) as { period: PeriodJson };
  if (read.period.noveltyStatus === 'VALIDADO') return;
  const answer = await page.request.post(`/api/v1/payroll/periods/${periodId}/validate`, {
    headers: await headers(page, { 'If-Match': `"${read.period.version}"` })
  });
  expect(answer.status()).toBe(200);
}

async function prepareOnScreen(page: Page, month: string): Promise<string> {
  await page.goto('/nomina/planillas');
  await page.getByTestId('prepare-run').click();
  const dialog = page.getByRole('dialog');
  await choosePeriod(page, dialog, month);
  await dialog.getByTestId('save-run').click();
  await expect(page).toHaveURL(/\/nomina\/planillas\/[0-9a-f-]{36}$/);
  return page.url().split('/').pop()!;
}

test.describe('UC-PRL-017 Prepare a run', () => {
  test('TC-PRL-017-03 HR prepares a run on screen and discards it', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Administrador planilla e2e ${Date.now()}`);
    let fileId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    try {
      fileId = (await openFile(page, employeeId, freshEmployeeCode())).id;
      const period = await openPeriod(page, DISCARD_MONTH);
      await validate(operations, period.id);

      await prepareOnScreen(page, DISCARD_MONTH);
      await expect(page.getByTestId('run-status')).toContainText('Borrador');
      await expect(page.getByTestId('run-totals')).toBeVisible();
      await expect(page.getByTestId('run-entry')).toBeVisible();
      await expect(page.getByTestId('run-employee').first()).toBeVisible();

      // The draft thrown away leaves the period free for another run (BR-PRL-030).
      await page.getByTestId('discard-run').click();
      await confirmDialog(page, 'Descartar');
      await expect(page.getByTestId('run-status')).toContainText('Descartada');
    } finally {
      await retire(browser, page, fileId, employeeId);
      await operations.context().close();
    }
  });
});

test.describe('UC-PRL-017 Prepare an aguinaldo or Bono 14 run (slice 20h, BR-PRL-036)', () => {
  test('TC-PRL-017-10 HR prepares an aguinaldo for the November period and discards it', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Administrador aguinaldo e2e ${Date.now()}`);
    let fileId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    try {
      fileId = (await openFile(page, employeeId, freshEmployeeCode())).id;
      const period = await openPeriod(page, BENEFIT_MONTH);
      await validate(operations, period.id);

      await page.goto('/nomina/planillas');
      await page.getByTestId('prepare-run').click();
      const dialog = page.getByRole('dialog');
      await choose(page, dialog.getByTestId('run-kind'), 'Aguinaldo');
      // The aguinaldo takes the period that closes its year, and the whole of it unless a half is chosen.
      await expect(dialog.getByTestId('benefit-hint')).toBeVisible();
      await expect(dialog.getByTestId('run-part')).toBeVisible();
      await choosePeriod(page, dialog, BENEFIT_MONTH);
      await dialog.getByTestId('save-run').click();
      await expect(page).toHaveURL(/\/nomina\/planillas\/[0-9a-f-]{36}$/);
      await expect(page.getByTestId('run-status')).toContainText('Borrador');
      await expect(page.getByTestId('run-employee').first()).toBeVisible();

      await page.getByTestId('discard-run').click();
      await confirmDialog(page, 'Descartar');
      await expect(page.getByTestId('run-status')).toContainText('Descartada');
    } finally {
      await retire(browser, page, fileId, employeeId);
      await operations.context().close();
    }
  });
});

test.describe('UC-PRL-022 Approve a run', () => {
  test('TC-PRL-022-03 another person approves the run on screen, it is voided', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Administrador planilla aprobada e2e ${Date.now()}`);
    let fileId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    const finance = await personPage(browser, USERS.finance);
    try {
      fileId = (await openFile(page, employeeId, freshEmployeeCode())).id;
      const period = await openPeriod(page, APPROVAL_MONTH);
      await validate(operations, period.id);
      const run = await prepareOnScreen(page, APPROVAL_MONTH);
      await page.getByTestId('submit-run').click();
      await confirmDialog(page, 'Enviar');
      await expect(page.getByTestId('run-status')).toContainText('En aprobación');
      // The preparer is barred from approving: the action is not offered to the person who prepared it (BR-PRL-030).
      await expect(page.getByTestId('approve-run')).toHaveCount(0);

      await finance.goto(`/nomina/planillas/${run}`);
      await finance.getByTestId('approve-run').click();
      await confirmDialog(finance, 'Aprobar');
      await expect(finance.getByTestId('run-status')).toContainText('Aprobada');
      await expect(finance.getByTestId('run-entry')).toBeVisible();

      // Anyone but the preparer may void it, with a reason: the finance manager, who holds payroll.void (BR-APR-007).
      await finance.getByTestId('void-run').click();
      await confirmDialog(finance, 'Anular', 'Planilla de prueba e2e');
      await expect(finance.getByTestId('run-status')).toContainText('Anulada');
      await expect(finance.getByTestId('run-voided')).toBeVisible();
    } finally {
      await retire(browser, page, fileId, employeeId);
      await operations.context().close();
      await finance.context().close();
    }
  });
});
