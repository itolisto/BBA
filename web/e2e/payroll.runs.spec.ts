import { type Locator, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { ConsoleErrors } from './support/console';
import {
  advanceBankId,
  sealedAdvance,
  applicationsOf,
  approveApplication,
  approveChange,
  approveOpening,
  confirmControl,
  createVerifiedEmployee,
  fileByCode,
  freshEmployeeCode,
  openFile,
  openedPeriod,
  payApplication,
  proposeChange,
  readRun,
  recordOpening,
  requestApplication,
  retire,
  runStep,
  setPaymentMethod,
  undoRun,
  validatedPeriod,
  verifyEveryBank
} from './support/payroll';
import { choose } from './support/inventory';
import { checkOnScreen } from './support/operator';
import { confirmDialog } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 20d, revised by T-PRL P1 and RUN-1: the payroll run (UC-PRL-017..029, UC-PRL-048; BR-PRL-030..033, BR-PRL-040, BR-PRL-051). Each spec
// opens a monthly period of its own month (a month no other spec or seed uses), validates it as the operations head over the API,
// and puts back what can be put back: a draft is discarded, an approved run and the payments of its lots are voided by a person who is
// not their preparer or recorder. A spec cannot end a file since V338 HR-1 (UC-PRL-009 is retired: a Baja is a movement that a run's
// approval authorises, covered in payroll.movements.spec.ts), so `retire` leaves each file active and deactivates its employee partner.
// The run's people are different users (RRHH prepares, OPE_JEF validates the period's novedades, CONTADOR reviews, FIN_GER authorizes
// and voids, TESORERIA pays). Nothing is closed (V338:Q5).

interface PeriodJson {
  id: string;
  version: number;
  noveltyStatus?: string;
}

// Months that no other spec or seed opens as a monthly period (attendance uses 2026-07 and 2026-08): each spec its own, because a
// validated period stays validated. The paid run's month comes before the other specs' employees were hired (2026-06-01), so their
// files, which stay active and unverified, are not in it; its own employee is hired earlier and the demo's assistant (2026-03-02) is in.
const DISCARD_MONTH = '2026-09';
const APPROVAL_MONTH = '2026-05';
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

/**
 * "Preparar planilla" for [month]'s monthly run on screen. The month's personnel control is confirmed first over the API (UC-PRL-111,
 * BR-PRL-076): a run of an ordinary kind is not prepared without it.
 */
async function prepareOnScreen(page: Page, month: string, periodId: string): Promise<string> {
  await confirmControl(page, periodId, 'MENSUAL');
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
    const employeeId = await createVerifiedEmployee(browser, `Administrador planilla e2e ${Date.now()}`);
    let fileId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    try {
      fileId = (await openFile(page, employeeId, freshEmployeeCode())).id;
      const period = await openPeriod(page, DISCARD_MONTH);
      await validate(operations, period.id);

      await prepareOnScreen(page, DISCARD_MONTH, period.id);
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
    const employeeId = await createVerifiedEmployee(browser, `Administrador aguinaldo e2e ${Date.now()}`);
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

  test('TC-PRL-017-26 an aguinaldo run nets the paid cash application as a negative line (T-PRL P4, BR-PRL-050)', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createVerifiedEmployee(browser, `Administrador aguinaldo e2e ${Date.now()}`);
    let fileId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    const finance = await personPage(browser, USERS.finance);
    const treasury = await personPage(browser, USERS.treasury);
    try {
      // Hired before the cycle of the November 2026 aguinaldo (1 December 2025 to 30 November 2026).
      const file = await openFile(page, employeeId, freshEmployeeCode(), '2025-06-01', 'MENSUAL', 450000, '2026-01-01');
      fileId = file.id;
      await approveOpening(finance, await recordOpening(page, file.id, { benefit: 'AGUINALDO', cycleStart: '2025-12-01', amount: 300000 }));
      const today = new Date(Date.now() - 6 * 3_600_000).toISOString().slice(0, 10);
      // The application is dated inside that cycle (a date after it would open the next cycle, with no balance); it is paid today.
      const application = await requestApplication(page, file.id, { benefit: 'AGUINALDO', amount: 100000, date: '2026-11-20' });
      await payApplication(treasury, await approveApplication(finance, application), today);
      expect((await applicationsOf(page, file.id))[0].status).toBe('PAGADA');

      const period = await openPeriod(page, BENEFIT_MONTH);
      await validate(operations, period.id);
      await page.goto('/nomina/planillas');
      await page.getByTestId('prepare-run').click();
      const dialog = page.getByRole('dialog');
      await choose(page, dialog.getByTestId('run-kind'), 'Aguinaldo');
      await choosePeriod(page, dialog, BENEFIT_MONTH);
      await dialog.getByTestId('save-run').click();
      await expect(page).toHaveURL(/\/nomina\/planillas\/[0-9a-f-]{36}$/);

      // The paid application is a negative earning line of the employee's gross: the cash already given is not paid twice.
      await page.locator(`tr[data-testid="run-employee"][data-code="${file.employeeCode}"]`).getByTestId('toggle-lines').click();
      const netted = page.locator('tr[data-concept="APLICACION_NETEADA"]');
      await expect(netted).toContainText('Aplicación neteada');
      await expect(netted).toContainText('1,000.00');

      await page.getByTestId('discard-run').click();
      await confirmDialog(page, 'Descartar');
      await expect(page.getByTestId('run-status')).toContainText('Descartada');
    } finally {
      await retire(browser, page, fileId, employeeId);
      await treasury.context().close();
      await finance.context().close();
      await operations.context().close();
    }
  });
});

// RUN-3 (UC-PRL-095, UC-PRL-087, BR-PRL-057): the month's entries of a fixed-salary file on the draft run's page. The month 2026-10 is used by
// no other monthly period; the file is hired earlier. The run is discarded at the end, which frees the period.
const ENTRIES_MONTH = '2026-10';

test.describe("UC-PRL-095 The month's entries on the run page (RUN-3)", () => {
  test('TC-PRL-095-10 TC-PRL-087-05 HR saves, edits and discards the entry of a file on the draft run', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createVerifiedEmployee(browser, `Administrador novedades del mes e2e ${Date.now()}`);
    let fileId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    try {
      const code = freshEmployeeCode();
      fileId = (await openFile(page, employeeId, code)).id;
      const period = await openPeriod(page, ENTRIES_MONTH);
      await validate(operations, period.id);

      await prepareOnScreen(page, ENTRIES_MONTH, period.id);
      await expect(page.getByTestId('monthly-entries')).toBeVisible();
      const row = page.getByTestId('entries-table').locator(`[data-code="${code}"]`);
      await expect(row).toHaveAttribute('data-status', 'NONE');

      // A first entry: hours, a bonus, and the support that hours need.
      await row.getByTestId('entry-edit').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('entry-hours').locator('input').fill('8.5');
      await dialog.getByTestId('entry-bonus').locator('input').fill('300');
      await dialog.getByTestId('save-entry').click();
      // The support is needed (hours above 0): the dialog stays open with its error.
      await expect(dialog.getByTestId('entry-error')).toBeVisible();
      await dialog.getByTestId('entry-support').locator('input').fill('Acta 2026-010');
      await dialog.getByTestId('save-entry').click();
      await expect(page.getByText('Novedades del mes guardadas.')).toBeVisible();
      await expect(row).toHaveAttribute('data-status', 'BORRADOR');
      await expect(row.getByTestId('entry-hours-cell')).toHaveText('8.5');
      await expect(row.getByTestId('entry-bonus-cell')).toContainText('300.00');

      // A second save replaces the first (the version goes as If-Match).
      await row.getByTestId('entry-edit').click();
      await dialog.getByTestId('entry-hours').locator('input').fill('2');
      await dialog.getByTestId('save-entry').click();
      await expect(row.getByTestId('entry-hours-cell')).toHaveText('2');

      // The run was computed before the entries: sending it is refused until it is recomputed.
      await page.getByTestId('recompute-run').click();
      await confirmDialog(page, 'Recalcular');

      // Discarded, the file is paid its standing values again.
      await row.getByTestId('entry-discard').click();
      await confirmDialog(page, 'Descartar');
      await expect(page.getByText('Novedades del mes descartadas.')).toBeVisible();
      await expect(row).toHaveAttribute('data-status', 'NONE');

      await page.getByTestId('discard-run').click();
      await confirmDialog(page, 'Descartar');
      await expect(page.getByTestId('run-status')).toContainText('Descartada');
    } finally {
      await retire(browser, page, fileId, employeeId);
      await operations.context().close();
    }
  });
});

// RUN-4 (UC-PRL-088, UC-PRL-089, BR-PRL-058..061): the month's deductions of an employee on the draft settlement. The same month as the
// entries (2026-10): the earlier test discards its run, which frees the period. Each test opens a file of its own.
test.describe("UC-PRL-088 The month's deductions on the run page (RUN-4)", () => {
  test('TC-PRL-088-12 HR sets a judicial deduction and a fee override on the draft settlement', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createVerifiedEmployee(browser, `Administrador descuentos e2e ${Date.now()}`);
    let fileId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    try {
      const code = freshEmployeeCode();
      fileId = (await openFile(page, employeeId, code)).id;
      const period = await openPeriod(page, ENTRIES_MONTH);
      await validate(operations, period.id);

      await prepareOnScreen(page, ENTRIES_MONTH, period.id);
      await expect(page.getByTestId('run-deductions')).toBeVisible();
      const row = page.getByTestId('deductions-table').locator(`[data-code="${code}"]`);
      await expect(row.getByTestId('deduction-judicial-cell')).toHaveText('—');
      const before = await page.getByTestId('run-totals').innerText();

      // A judicial amount needs its court order: the dialog stays open with its error.
      await row.getByTestId('deduction-edit').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('judicial-amount').locator('input').fill('500');
      await dialog.getByTestId('save-deductions').click();
      await expect(dialog.getByTestId('deduction-error')).toBeVisible();
      await dialog.getByTestId('court-order').locator('input').fill('Juzgado 3 de Familia, oficio 2026-14');

      // The fee of the month is an amount, with the authorisation that backs it.
      await choose(page, dialog.getByTestId('fee-mode'), 'Un monto');
      await dialog.getByTestId('fee-amount').locator('input').fill('75');
      await dialog.getByTestId('fee-reference').locator('input').fill('Acta 12');
      await dialog.getByTestId('save-deductions').click();
      await expect(page.getByText('Descuentos del mes guardados.')).toBeVisible();

      // Saved after the computation: the run is recomputed to take the deductions.
      await page.getByTestId('recompute-run').click();
      await confirmDialog(page, 'Recalcular');
      await expect(row.getByTestId('deduction-judicial-cell')).toContainText('500.00');
      await expect(row.getByTestId('deduction-fee-cell')).toContainText('75.00');
      await expect(page.getByTestId('run-totals')).not.toHaveText(before);

      // After a reload the dialog starts from what the run stores (UC-PRL-127), so a save with the judicial amount cleared takes only that
      // away: the court order is gone with it, and the fee override saved earlier stays.
      await page.reload();
      await row.getByTestId('deduction-edit').click();
      await expect(dialog.getByTestId('judicial-amount').locator('input')).toHaveValue('500.00');
      await expect(dialog.getByTestId('court-order').locator('input')).toHaveValue('Juzgado 3 de Familia, oficio 2026-14');
      await expect(dialog.getByTestId('fee-amount').locator('input')).toHaveValue('75.00');
      await expect(dialog.getByTestId('fee-reference').locator('input')).toHaveValue('Acta 12');
      await dialog.getByTestId('judicial-amount').locator('input').fill('');
      await dialog.getByTestId('save-deductions').click();
      await expect(dialog).toHaveCount(0);
      await page.getByTestId('recompute-run').click();
      await confirmDialog(page, 'Recalcular');
      await expect(row.getByTestId('deduction-judicial-cell')).toHaveText('—');
      await expect(row.getByTestId('deduction-fee-cell')).toContainText('75.00');

      await page.getByTestId('discard-run').click();
      await confirmDialog(page, 'Descartar');
      await expect(page.getByTestId('run-status')).toContainText('Descartada');
    } finally {
      await retire(browser, page, fileId, employeeId);
      await operations.context().close();
    }
  });
});

// GEN-11 (UC-PRL-088 E3, UC-PRL-089 E3): a save is checked against the run's version and against the version of the employee's own row,
// so another employee's save is no conflict, a recomputation asks only to save again and the same employee's save shows both values.
test.describe('UC-PRL-088 UC-PRL-089 Deductions and ISR saved by two people (GEN-11)', () => {
  interface Stored {
    runVersion: number;
    deductions: { employeeId: string; rowVersion: number; judicialAmount: number; courtOrder: string | null }[];
    isrEntries: { employeeId: string; rowVersion: number; amount: number | null; reference: string | null }[];
  }

  const storedOf = async (page: Page, runId: string): Promise<Stored> =>
    (await (await page.request.get(`/api/v1/payroll/runs/${runId}/deductions`)).json()) as Stored;

  /** Another person's save through the API, while a dialog is open: it reads what is stored first, as that person would. */
  async function saveElsewhere(page: Page, runId: string, kind: 'deductions' | 'isr', employeeId: string, data: object): Promise<void> {
    const stored = await storedOf(page, runId);
    const rows = kind === 'isr' ? stored.isrEntries : stored.deductions;
    const answer = await page.request.put(`/api/v1/payroll/runs/${runId}/${kind}/${employeeId}`, {
      headers: await headers(page, { 'If-Match': `"${stored.runVersion}"` }),
      data: { ...data, expectedRowVersion: rows.find((row) => row.employeeId === employeeId)?.rowVersion ?? 0 }
    });
    expect(answer.status(), await answer.text()).toBe(200);
  }

  test("TC-PRL-088-23 another employee's save goes unnoticed, a recomputation asks to save again, the same employee's shows both", async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createVerifiedEmployee(browser, `Administrador conflicto e2e ${Date.now()}`);
    const otherId = await createVerifiedEmployee(browser, `Segundo conflicto e2e ${Date.now()}`);
    let fileId: string | null = null;
    let otherFileId: string | null = null;
    let runId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    try {
      const code = freshEmployeeCode();
      fileId = (await openFile(page, employeeId, code)).id;
      otherFileId = (await openFile(page, otherId, freshEmployeeCode())).id;
      const period = await openPeriod(page, ENTRIES_MONTH);
      await validate(operations, period.id);
      const id = await prepareOnScreen(page, ENTRIES_MONTH, period.id);
      runId = id;
      const row = page.getByTestId('deductions-table').locator(`[data-code="${code}"]`);
      const own = async () => (await storedOf(page, id)).deductions.find((item) => item.employeeId === fileId);
      const judicial = (judicialAmount: number, courtOrder: string) => ({ judicialAmount, courtOrder, advances: null });
      const dialog = page.getByRole('dialog');
      const notice = dialog.getByTestId('conflict-notice');

      // Another employee's row is saved while the dialog is open: no conflict, the press saves.
      await row.getByTestId('deduction-edit').click();
      await dialog.getByTestId('judicial-amount').locator('input').fill('500');
      await dialog.getByTestId('court-order').locator('input').fill('Juzgado 1, oficio 1');
      await saveElsewhere(page, id, 'deductions', otherFileId, judicial(10_000, 'Juzgado 2, oficio 2'));
      await dialog.getByTestId('save-deductions').click();
      await expect(dialog).toHaveCount(0);
      expect((await own())?.judicialAmount).toBe(50_000);

      // The run is recomputed while the dialog is open: said so, this employee's data did not move, and the next press saves.
      await row.getByTestId('deduction-edit').click();
      await dialog.getByTestId('judicial-amount').locator('input').fill('600');
      await runStep(page, await readRun(page, id), 'recompute');
      await dialog.getByTestId('save-deductions').click();
      await expect(notice).toContainText('los de este empleado no cambiaron');
      await expect(notice).toBeFocused();
      await expect(notice.locator('table')).toHaveCount(0);
      await expect(dialog.getByTestId('save-deductions')).toContainText('Guardar');
      expect((await own())?.judicialAmount).toBe(50_000);
      await dialog.getByTestId('save-deductions').click();
      await expect(dialog).toHaveCount(0);
      expect((await own())?.judicialAmount).toBe(60_000);

      // The same employee's row is saved while the dialog is open: what moved is shown, and only "Sobrescribir" writes.
      await row.getByTestId('deduction-edit').click();
      await dialog.getByTestId('judicial-amount').locator('input').fill('700');
      await saveElsewhere(page, id, 'deductions', fileId, judicial(30_000, 'Juzgado 3, oficio 3'));
      await dialog.getByTestId('save-deductions').click();
      await expect(notice).toContainText('Otra persona cambió estos datos mientras usted los editaba');
      await expect(notice.locator('tbody tr')).toHaveCount(2);
      await expect(notice.locator('tr[data-field="judicialAmount"] td')).toHaveText([/300\.00/, /700\.00/]);
      await expect(notice.locator('tr[data-field="courtOrder"] td')).toHaveText(['Juzgado 3, oficio 3', 'Juzgado 1, oficio 1']);
      expect((await own())?.judicialAmount).toBe(30_000);
      await dialog.getByTestId('save-deductions').filter({ hasText: 'Sobrescribir' }).click();
      await expect(dialog).toHaveCount(0);
      expect(await own()).toMatchObject({ judicialAmount: 70_000, courtOrder: 'Juzgado 1, oficio 1' });
    } finally {
      // The draft holds the month other specs prepare, so it goes even when a step above failed.
      if (runId) await runStep(page, await readRun(page, runId), 'discard');
      await retire(browser, page, fileId, employeeId);
      await retire(browser, page, otherFileId, otherId);
      await operations.context().close();
    }
  });

  test("TC-PRL-089-10 the same employee's ISR saved while the dialog is open is shown, and only Sobrescribir writes", async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createVerifiedEmployee(browser, `Administrador ISR conflicto e2e ${Date.now()}`);
    let fileId: string | null = null;
    let runId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    try {
      const code = freshEmployeeCode();
      fileId = (await openFile(page, employeeId, code)).id;
      const period = await openPeriod(page, ENTRIES_MONTH);
      await validate(operations, period.id);
      const id = await prepareOnScreen(page, ENTRIES_MONTH, period.id);
      runId = id;
      const row = page.getByTestId('deductions-table').locator(`[data-code="${code}"]`);
      const own = async () => (await storedOf(page, id)).isrEntries.find((entry) => entry.employeeId === fileId);
      const dialog = page.getByRole('dialog');
      const notice = dialog.getByTestId('conflict-notice');

      await row.getByTestId('isr-edit').click();
      await dialog.getByTestId('isr-amount').locator('input').fill('120');
      await dialog.getByTestId('isr-reference').locator('input').fill('Constancia 1');
      await saveElsewhere(page, id, 'isr', fileId, { mode: 'OPERADOR', amount: 8_000, reference: 'Constancia 2' });
      await dialog.getByTestId('save-isr').click();
      await expect(notice).toContainText('Otra persona cambió estos datos mientras usted los editaba');
      await expect(notice.locator('tr[data-field="amount"] td')).toHaveText([/80\.00/, /120\.00/]);
      await expect(notice.locator('tr[data-field="reference"] td')).toHaveText(['Constancia 2', 'Constancia 1']);
      expect((await own())?.amount).toBe(8_000);
      await dialog.getByTestId('save-isr').filter({ hasText: 'Sobrescribir' }).click();
      await expect(dialog).toHaveCount(0);
      expect(await own()).toMatchObject({ amount: 12_000, reference: 'Constancia 1' });
    } finally {
      if (runId) await runStep(page, await readRun(page, runId), 'discard');
      await retire(browser, page, fileId, employeeId);
      await operations.context().close();
    }
  });
});

test.describe('UC-PRL-089 The ISR of the month on the run page (RUN-4)', () => {
  test('TC-PRL-089-07 HR types the ISR of the month of a file on the draft settlement', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createVerifiedEmployee(browser, `Administrador ISR del mes e2e ${Date.now()}`);
    let fileId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    try {
      const code = freshEmployeeCode();
      fileId = (await openFile(page, employeeId, code)).id;
      const period = await openPeriod(page, ENTRIES_MONTH);
      await validate(operations, period.id);

      await prepareOnScreen(page, ENTRIES_MONTH, period.id);
      const row = page.getByTestId('deductions-table').locator(`[data-code="${code}"]`);

      await row.getByTestId('isr-edit').click();
      const dialog = page.getByRole('dialog');
      // The amount may be 0, but the reference is needed.
      await dialog.getByTestId('isr-amount').locator('input').fill('120');
      await dialog.getByTestId('save-isr').click();
      await expect(dialog.getByTestId('isr-error')).toBeVisible();
      await dialog.getByTestId('isr-reference').locator('input').fill('Constancia de retención 2026-10');
      await dialog.getByTestId('save-isr').click();
      await expect(page.getByText('ISR del mes guardado.')).toBeVisible();

      await page.getByTestId('recompute-run').click();
      await confirmDialog(page, 'Recalcular');
      await expect(row.getByTestId('deduction-isr-cell')).toContainText('120.00');

      // After a reload the dialog starts from the entry the run stores (UC-PRL-127).
      await page.reload();
      await row.getByTestId('isr-edit').click();
      await expect(dialog.getByTestId('isr-amount').locator('input')).toHaveValue('120.00');
      await expect(dialog.getByTestId('isr-reference').locator('input')).toHaveValue('Constancia de retención 2026-10');
      await dialog.getByRole('button', { name: 'Cancelar' }).click();

      await page.getByTestId('discard-run').click();
      await confirmDialog(page, 'Descartar');
      await expect(page.getByTestId('run-status')).toContainText('Descartada');
    } finally {
      await retire(browser, page, fileId, employeeId);
      await operations.context().close();
    }
  });
});

// RUN-5 read-only half (UC-PRL-091, UC-PRL-092, UC-PRL-093, BR-PRL-062): the preparer's cards and the operator report on the draft run's
// page, and the accountant reading the report of the submitted run. Same month as the entries above (a month no other spec opens as a
// monthly period; the specs of one file run one after the other), the run discarded and the file retired at the end. The submission's
// check of the report is the gate's, built later, so the checker of the report stays empty here.
test.describe.serial('UC-PRL-091..093 The operator cards and report on the run page (RUN-5)', () => {
  test('TC-PRL-091-16 TC-PRL-092-14 TC-PRL-093-08 cards go stale with the figures, the report takes the next revision, the accountant reads it', async ({
    page,
    browser
  }) => {
    test.setTimeout(180_000);
    const errors = new ConsoleErrors();
    errors.watch(page);
    await signIn(page, USERS.hr);
    const employeeId = await createVerifiedEmployee(browser, `Administrador fichas e2e ${Date.now()}`);
    let fileId: string | null = null;
    let runId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    const contador = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const readerErrors = new ConsoleErrors();
    readerErrors.watch(contador);
    try {
      const code = freshEmployeeCode();
      fileId = (await openFile(page, employeeId, code)).id;
      const period = await openPeriod(page, ENTRIES_MONTH);
      await validate(operations, period.id);
      runId = await prepareOnScreen(page, ENTRIES_MONTH, period.id);

      // "Fichas": the employee waits ("Pendiente"); the report is not offered while a card is missing.
      const row = page.getByTestId('operator-cards').locator(`tr[data-testid="card-row"][data-code="${code}"]`);
      await expect(row).toHaveAttribute('data-state', 'MISSING');
      await expect(row.getByTestId('card-state')).toHaveText('Pendiente');
      await expect(page.getByTestId('operator-report-panel').getByTestId('report-none')).toBeVisible();
      await expect(page.getByTestId('generate-report').locator('button')).toBeDisabled();
      await expect(page.getByTestId('report-blocked')).toBeVisible();

      // Saving a card records who and when, and leaves the run as it was.
      await row.getByTestId('save-card').click();
      await expect(row).toHaveAttribute('data-state', 'CURRENT');
      await expect(row.getByTestId('card-state')).toHaveText('Guardada');
      await expect(row.getByTestId('card-saver')).not.toHaveText('—');

      // An entry saved after the card moves that employee's figures: the card is "Desactualizada" and is saved again after the recomputation.
      const entry = page.getByTestId('entries-table').locator(`[data-code="${code}"]`);
      const setHours = async (hours: string) => {
        await entry.getByTestId('entry-edit').click();
        const dialog = page.getByRole('dialog');
        await dialog.getByTestId('entry-hours').locator('input').fill(hours);
        await dialog.getByTestId('entry-support').locator('input').fill('Acta 2026-010');
        await dialog.getByTestId('save-entry').click();
        await expect(page.getByRole('dialog')).toHaveCount(0);
      };
      await setHours('4');
      await expect(row).toHaveAttribute('data-state', 'STALE');
      await expect(row.getByTestId('card-state')).toHaveText('Desactualizada');
      await page.getByTestId('recompute-run').click();
      await confirmDialog(page, 'Recalcular');
      await expect(page.getByTestId('run-stale')).toHaveCount(0);
      await expect(row).toHaveAttribute('data-state', 'STALE');
      await row.getByTestId('save-card').click();
      await expect(row).toHaveAttribute('data-state', 'CURRENT');

      // The other files of the run are saved at once; then the report can be generated: its first revision, current, with the employee's card.
      await page.getByTestId('save-all-cards').click();
      await expect(page.getByTestId('cards-summary')).toHaveAttribute('data-pending', '0');
      const panel = page.getByTestId('operator-report-panel');
      // TC-PRL-092-14, the last step: "Enviar" waits for the report and the operator's check of it.
      const send = page.getByTestId('submit-run').locator('button');
      await expect(page.getByTestId('operator-hint')).toHaveAttribute('data-block', 'NO_REPORT');
      await expect(send).toBeDisabled();
      await page.getByTestId('generate-report').click();
      await expect(panel.getByTestId('report-number')).toHaveText(/-OP1$/);
      await expect(panel.getByTestId('report-state')).toHaveAttribute('data-state', 'CURRENT');
      await expect(panel.getByTestId('report-state')).toHaveText('Vigente');
      await expect(panel.getByTestId('report-generated')).toContainText('Generado por');
      await expect(panel.getByTestId('report-checked')).toContainText('Sin revisar');
      // The detail (employees, totals, dimensions) is folded until asked for.
      await panel.getByTestId('toggle-report').click();
      const reported = panel.locator(`tr[data-testid="report-employee"][data-code="${code}"]`);
      await expect(reported.getByTestId('report-card')).toHaveAttribute('data-state', 'CURRENT');
      await expect(panel.getByTestId('report-totals')).toBeVisible();
      await expect(panel.getByTestId('dimension-readout')).toBeVisible();
      await expect(panel.getByTestId('print-report')).toBeVisible();

      // The figures move: the report is "Desactualizado" until the cards and a new report are made: `-OP2`, the first one kept.
      await setHours('6');
      await page.getByTestId('recompute-run').click();
      await confirmDialog(page, 'Recalcular');
      await expect(panel.getByTestId('report-state')).toHaveAttribute('data-state', 'STALE');
      await expect(panel.getByTestId('report-state')).toHaveText('Desactualizado');
      await expect(panel.getByTestId('report-stale')).toBeVisible();
      await expect(page.getByTestId('generate-report').locator('button')).toBeDisabled();
      await expect(page.getByTestId('operator-hint')).toHaveAttribute('data-block', 'CARDS');
      await expect(send).toBeDisabled();
      await page.getByTestId('save-all-cards').click();
      await expect(page.getByTestId('cards-summary')).toHaveAttribute('data-pending', '0');
      await expect(page.getByTestId('operator-hint')).toHaveAttribute('data-block', 'STALE');
      await page.getByTestId('generate-report').click();
      await expect(panel.getByTestId('report-number')).toHaveText(/-OP2$/);
      await expect(panel.getByTestId('report-state')).toHaveAttribute('data-state', 'CURRENT');
      await expect(page.getByTestId('generate-report')).toHaveCount(0);

      // The current report, generated by the sender, opens the box; "Enviar" opens only once it is ticked.
      const checkbox = page.getByTestId('operator-checked').getByRole('checkbox');
      await expect(page.getByTestId('operator-hint')).toHaveCount(0);
      await expect(checkbox).toBeEnabled();
      await expect(checkbox).not.toBeChecked();
      await expect(send).toBeDisabled();
      await checkbox.check();
      await expect(send).toBeEnabled();
      await checkbox.uncheck();
      await expect(send).toBeDisabled();
      await checkbox.check();

      // The run goes to the accountant, who reads the report with the cards as they were saved and the readout of the dimensions.
      await verifyEveryBank(page.context().browser()!);
      await send.click();
      await confirmDialog(page, 'Enviar');
      await expect(page.getByTestId('run-status')).toContainText('En revisión');
      await contador.goto(`/nomina/planillas/${runId}`);
      const read = contador.getByTestId('operator-report-panel');
      await expect(read.getByTestId('report-number')).toHaveText(/-OP2$/);
      await expect(read.getByTestId('report-state')).toHaveAttribute('data-state', 'FROZEN');
      await expect(read.getByTestId('report-generated')).toContainText('Generado por');
      await expect(read.getByTestId('generate-report')).toHaveCount(0);
      await read.getByTestId('toggle-report').click();
      await expect(read.locator(`tr[data-testid="report-employee"][data-code="${code}"]`).getByTestId('report-card')).toHaveAttribute(
        'data-state',
        'FROZEN'
      );
      await expect(read.getByTestId('dimension-summary')).toBeVisible();
      // A tuple that does not net is marked and says it does not block; one that nets shows no note.
      const balanced = await read.getByTestId('dimension-readout').getAttribute('data-balanced');
      await expect(read.getByTestId('dimension-note')).toHaveCount(balanced === 'true' ? 0 : 1);
      // The cards of a sent run are read-only.
      await expect(contador.getByTestId('cards-readonly')).toBeVisible();
      await expect(contador.getByTestId('save-card')).toHaveCount(0);
      expect(errors.messages, 'the preparer page logs no console error').toEqual([]);
      expect(readerErrors.messages, 'the accountant page logs no console error').toEqual([]);
    } finally {
      if (runId) await undoRun({ hr: page, contador, finance }, runId).catch(() => undefined);
      await retire(browser, page, fileId, employeeId);
      await operations.context().close();
      await contador.context().close();
      await finance.context().close();
    }
  });
});

test.describe('UC-PRL-023 Return a run', () => {
  test('TC-PRL-023-05 the accountant returns a submitted run with a reason, the preparer sees it and discards the draft', async ({
    page,
    browser
  }) => {
    await verifyEveryBank(browser);
    await signIn(page, USERS.hr);
    const employeeId = await createVerifiedEmployee(browser, `Administrador planilla devuelta e2e ${Date.now()}`);
    let fileId: string | null = null;
    const operations = await personPage(browser, USERS.operations);
    const accountant = await personPage(browser, USERS.contador);
    try {
      fileId = (await openFile(page, employeeId, freshEmployeeCode())).id;
      const period = await validatedPeriod({ hr: page, operations }, DISCARD_MONTH);
      const run = await prepareOnScreen(page, DISCARD_MONTH, period);
      await verifyEveryBank(page.context().browser()!);
      await checkOnScreen(page);
      await page.getByTestId('submit-run').click();
      await confirmDialog(page, 'Enviar');
      await expect(page.getByTestId('run-status')).toContainText('En revisión');

      await accountant.goto(`/nomina/planillas/${run}`);
      await expect(accountant.getByTestId('run-status')).toContainText('En revisión');
      // The accountant may review or return it; the approval's actions are not hers.
      await expect(accountant.getByTestId('review-run')).toBeVisible();
      await expect(accountant.getByTestId('approve-run')).toHaveCount(0);
      await accountant.getByTestId('return-run').click();
      await confirmDialog(accountant, 'Devolver', 'Falta revisar las horas extra');
      await expect(accountant.getByTestId('run-status')).toContainText('Borrador');
      await expect(accountant.getByTestId('run-returned')).toContainText('Falta revisar las horas extra');

      // The preparer finds the draft with the reason, and may discard it (BR-PRL-030).
      await page.reload();
      await expect(page.getByTestId('run-status')).toContainText('Borrador');
      await expect(page.getByTestId('run-returned')).toContainText('Falta revisar las horas extra');
      await page.getByTestId('discard-run').click();
      await confirmDialog(page, 'Descartar');
      await expect(page.getByTestId('run-status')).toContainText('Descartada');
    } finally {
      await retire(browser, page, fileId, employeeId);
      await operations.context().close();
      await accountant.context().close();
    }
  });
});

test.describe('UC-PRL-021 Submit a run (T-PRL P3)', () => {
  test("TC-PRL-021-05 TC-PRL-019-06 a run is not sent while a pay change of its file is pending, and is once it is decided; the page warns and shows the loan's balance", async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    await verifyEveryBank(browser);
    const employeeId = await createVerifiedEmployee(browser, `Administrador planilla pendiente e2e ${Date.now()}`);
    let fileId: string | null = null;
    let runId = '';
    const operations = await personPage(browser, USERS.operations);
    const accountant = await personPage(browser, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    try {
      const code = freshEmployeeCode();
      fileId = (await openFile(page, employeeId, code)).id;
      const period = await validatedPeriod({ hr: page, operations }, DISCARD_MONTH);
      // A loan of Q12,000.00 in force from the month's first day, decided by another person: the run takes its instalment and its page
      // shows the balance before it (UC-PRL-019, R-43).
      const loan = await proposeChange(page, fileId, {
        kind: 'PRESTAMO',
        principal: 1_200_000,
        amount: 100_000,
        effectiveFrom: '2026-09-01',
        support: 'AUT-E2E-0019'
      });
      await approveChange(finance, loan);
      // A commission dated in the run's month, proposed and not decided: the run would pay the previous value (BR-PRL-042).
      const change = await proposeChange(page, fileId, { kind: 'COMISION', amount: 150_000, effectiveFrom: '2026-09-01' });
      runId = await prepareOnScreen(page, DISCARD_MONTH, period);
      // The draft warns before the submission does: the file's code, and the loan's balance before the instalment (TC-PRL-019-06).
      await expect(page.getByTestId('run-pending-employees')).toContainText(code);
      const employee = page.getByTestId('run-employee').filter({ has: page.locator(`.code:text-is("${code}")`) });
      await expect(employee.getByTestId('run-loan-balance')).toContainText('12,000.00');
      await employee.getByTestId('toggle-lines').click();
      await expect(
        page.locator('[data-testid="run-line"][data-concept="PRESTAMO_ABONO"]').getByTestId('run-line-loan-balance')
      ).toContainText('12,000.00');
      await verifyEveryBank(page.context().browser()!);
      await checkOnScreen(page);
      await page.getByTestId('submit-run').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByRole('button', { name: 'Enviar', exact: true }).click();
      await expect(dialog.getByRole('alert')).toContainText('pendientes de aprobar');
      await expect(dialog.getByRole('alert')).toContainText(code);
      await dialog.getByRole('button', { name: 'Cancelar' }).click();
      await expect(page.getByTestId('run-status')).toContainText('Borrador');

      // Once another person decides it, the warning is gone and the run goes to review.
      await approveChange(finance, change);
      await page.reload();
      await expect(page.getByTestId('run-pending-employees')).toHaveCount(0);
      await verifyEveryBank(page.context().browser()!);
      await checkOnScreen(page);
      await page.getByTestId('submit-run').click();
      await confirmDialog(page, 'Enviar');
      await expect(page.getByTestId('run-status')).toContainText('En revisión');
    } finally {
      try {
        if (runId) await undoRun({ hr: page, contador: accountant, finance }, runId);
      } finally {
        await retire(browser, page, fileId, employeeId);
        await operations.context().close();
        await accountant.context().close();
        await finance.context().close();
      }
    }
  });
});

// One run through its whole flow, with a person for each step: RRHH sends it, the accountant reviews it, the finance manager
// authorizes it, which opens its first lot, and treasury pays the lot (the entries NOM and PROV), a transfer for one employee and a cheque for the
// demo's assistant (switched to cheque for the spec). The state is shared by the tests of the block, which run one after the other.
test.describe.serial('UC-PRL-048, UC-PRL-022, UC-PRL-026 The run through review, authorization and the payment of its lot', () => {
  const people = {} as { hr: Page; operations: Page; contador: Page; finance: Page; treasury: Page; admin: Page };
  let employeeId = '';
  let fileId = '';
  let assistantFileId = '';
  let assistantMethod: 'TRANSFERENCIA' | 'CHEQUE' = 'TRANSFERENCIA';
  let runId = '';
  let runNumber = '';
  let lotNumber = '';
  let approvalPeriod = '';
  const chequeNumber = String(Date.now());
  const transferReference = `TR-${Date.now()}`;

  test.beforeAll(async ({ browser }) => {
    test.setTimeout(180_000);
    people.hr = await personPage(browser, USERS.hr);
    people.operations = await personPage(browser, USERS.operations);
    people.contador = await personPage(browser, USERS.contador);
    people.finance = await personPage(browser, USERS.finance);
    people.treasury = await personPage(browser, USERS.treasury);
    people.admin = await personPage(browser, USERS.admin);
    // An employee paid by transfer, with verified bank details; the demo's assistant (A-0001, details not verified) paid by cheque.
    employeeId = await createVerifiedEmployee(browser, `Administrador planilla pagada e2e ${Date.now()}`);
    fileId = (await openFile(people.hr, employeeId, freshEmployeeCode(), '2026-01-15')).id;
    const assistant = await fileByCode(people.hr, 'A-0001');
    assistantFileId = assistant.id;
    assistantMethod = (await setPaymentMethod(people.hr, assistant.id, 'CHEQUE')).paymentMethod;
    approvalPeriod = await validatedPeriod(people, APPROVAL_MONTH);
  });

  test.afterAll(async ({ browser }) => {
    try {
      if (runId) await undoRun(people, runId);
    } finally {
      if (assistantFileId) await setPaymentMethod(people.hr, assistantFileId, assistantMethod);
      await retire(browser, people.hr, fileId || null, employeeId || null);
      for (const person of Object.values(people)) await person.context().close();
    }
  });

  test('TC-PRL-048-07 TC-PRL-022-03 RRHH sends the run, the accountant reviews it, the finance manager authorizes it', async () => {
    const { hr, contador, finance } = people;
    // "Autorizaciones" has nothing for a person with no step of the flow.
    await hr.goto('/nomina/autorizaciones');
    await expect(hr.getByTestId('approvals-none')).toBeVisible();

    runId = await prepareOnScreen(hr, APPROVAL_MONTH, approvalPeriod);
    runNumber = (await hr.getByRole('heading', { level: 1 }).first().textContent())?.trim() ?? '';
    await verifyEveryBank(hr.context().browser()!);
    await checkOnScreen(hr);
    await hr.getByTestId('submit-run').click();
    await confirmDialog(hr, 'Enviar');
    await expect(hr.getByTestId('run-status')).toContainText('En revisión');
    // The preparer has no step of the flow after sending (BR-PRL-030).
    await expect(hr.getByTestId('review-run')).toHaveCount(0);
    await expect(hr.getByTestId('approve-run')).toHaveCount(0);

    // The accountant finds it in her tray and reviews it.
    await contador.goto('/nomina/autorizaciones');
    await expect(contador.getByTestId('tray-review').locator(`tr[data-number="${runNumber}"]`)).toBeVisible();
    await contador.getByTestId('tray-review').locator(`tr[data-number="${runNumber}"]`).getByTestId('approval-link').click();
    await expect(contador).toHaveURL(new RegExp(`/nomina/planillas/${runId}$`));
    await contador.getByTestId('review-run').click();
    await confirmDialog(contador, 'Revisar');
    await expect(contador.getByTestId('run-status')).toContainText('Validada');
    await expect(contador.getByTestId('approve-run')).toHaveCount(0);
    await expect(contador.getByTestId('return-run')).toHaveCount(0);

    // "Autorizar" appears for the finance manager.
    await finance.goto(`/nomina/planillas/${runId}`);
    await expect(finance.getByTestId('run-status')).toContainText('Validada');
    await expect(finance.getByTestId('return-run')).toBeVisible();
    await finance.getByTestId('approve-run').click();
    await confirmDialog(finance, 'Autorizar');
    await expect(finance.getByTestId('run-status')).toContainText('Autorizada');
    // Nothing is closed: the approval opens the run's first lot, waiting for its payment (BR-PRL-051).
    await expect(finance.getByTestId('close-run')).toHaveCount(0);
    const lots = finance.getByTestId('run-lot');
    await expect(lots).toHaveCount(1);
    await expect(lots.first()).toHaveAttribute('data-status', 'POR_PAGAR');
    lotNumber = (await lots.first().getByTestId('lot-link').textContent())?.trim() ?? '';
    expect(lotNumber).toMatch(/^LOT-2026-\d{6}$/);
    // Nothing is posted yet: the entry is a preview (BR-PRL-031).
    await expect(finance.getByTestId('run-entry')).toBeVisible();
    await expect(finance.getByTestId('run-approval')).not.toContainText('PL-');
  });

  test('TC-PRL-023-10 Gerencia returns the approved run with a reason: the draft shows it, no lot is listed, and the run is sent and approved again', async () => {
    const { hr, contador, finance, admin } = people;
    // The approver of the round cannot return what she approved; another holder of the approval does.
    await finance.goto(`/nomina/planillas/${runId}`);
    await expect(finance.getByTestId('run-lot')).toHaveCount(1);
    await admin.goto(`/nomina/planillas/${runId}`);
    await expect(admin.getByTestId('run-status')).toContainText('Autorizada');
    await admin.getByTestId('return-run').click();
    await confirmDialog(admin, 'Devolver', 'Falta un descuento del mes');
    await expect(admin.getByTestId('run-status')).toContainText('Borrador');
    await expect(admin.getByTestId('run-returned')).toContainText('Falta un descuento del mes');
    await expect(admin.getByTestId('run-lot')).toHaveCount(0);

    // The preparer sends it again and it takes the whole flow once more: its first lot opens anew.
    await hr.goto(`/nomina/planillas/${runId}`);
    await expect(hr.getByTestId('run-returned')).toContainText('Falta un descuento del mes');
    await verifyEveryBank(hr.context().browser()!);
    await checkOnScreen(hr);
    await hr.getByTestId('submit-run').click();
    await confirmDialog(hr, 'Enviar');
    await expect(hr.getByTestId('run-status')).toContainText('En revisión');
    await contador.goto(`/nomina/planillas/${runId}`);
    await contador.getByTestId('review-run').click();
    await confirmDialog(contador, 'Revisar');
    await expect(contador.getByTestId('run-status')).toContainText('Validada');
    await finance.goto(`/nomina/planillas/${runId}`);
    await finance.getByTestId('approve-run').click();
    await confirmDialog(finance, 'Autorizar');
    await expect(finance.getByTestId('run-status')).toContainText('Autorizada');
    const lots = finance.getByTestId('run-lot');
    await expect(lots).toHaveCount(1);
    await expect(lots.first()).toHaveAttribute('data-status', 'POR_PAGAR');
    lotNumber = (await lots.first().getByTestId('lot-link').textContent())?.trim() ?? '';
    expect(lotNumber).toMatch(/^LOT-2026-\d{6}$/);
  });

  test('TC-PRL-026-08 TC-PRL-026-05 TC-PRL-026-24 TC-PRL-050-07 treasury pays the lot: a transfer and a cheque', async () => {
    const { treasury } = people;
    // "Lotes de nómina" lists the lot with its split: one employee by transfer, one by cheque.
    await treasury.goto('/nomina/lotes');
    const batch = treasury.getByTestId('batches').locator(`tr[data-number="${lotNumber}"]`);
    await expect(batch).toHaveAttribute('data-status', 'POR_PAGAR');
    // The run holds every active employee: the count of transfers is read from the run, the cheque is the assistant's alone.
    const before = await readRun(treasury, runId);
    const transfers = before.employees.filter((e) => e.paymentMethod === 'TRANSFERENCIA' && e.net > 0).length;
    expect(transfers).toBeGreaterThan(0);
    await expect(batch.getByTestId('batch-transfer')).toContainText(`(${transfers})`);
    await expect(batch.getByTestId('batch-cheques')).toContainText('(1)');
    await batch.getByTestId('batch-pay').click();
    await expect(treasury).toHaveURL(new RegExp(`/nomina/planillas/${runId}$`));
    await expect(treasury.getByTestId('run-status')).toContainText('Autorizada');
    await expect(treasury.getByTestId('lot-bank-file')).toHaveCount(0);

    await treasury.getByTestId('pay-lot').click();
    const dialog = treasury.getByRole('dialog');
    await expect(dialog.getByTestId('pay-split')).toContainText(`${transfers} empleado(s) por transferencia`);
    await expect(dialog.getByTestId('pay-cheque')).toHaveCount(1);
    await expect(dialog.getByTestId('pay-cheque')).toHaveAttribute('data-code', 'A-0001');
    await dialog.getByTestId('pay-bank').locator('mat-form-field').click();
    await treasury.getByRole('option', { name: /BAC Monetaria quetzales/ }).click();
    await dialog.getByTestId('pay-reference').locator('input').fill(transferReference);
    await dialog.getByTestId('pay-cheque').locator('input').fill(chequeNumber);

    await dialog.getByTestId('save-pay').click();
    await expect(treasury.getByRole('dialog')).toHaveCount(0);

    // The only lot is paid, so the run is paid (RUN-1).
    await expect(treasury.getByTestId('run-status')).toContainText('Pagada');
    await expect(treasury.getByTestId('run-lot').first()).toHaveAttribute('data-status', 'PAGADO');
    await expect(treasury.getByTestId('run-payment-lot')).toHaveText(lotNumber);
    await expect(treasury.getByTestId('run-payment-split')).toContainText(transferReference);
    await expect(treasury.getByTestId('run-payment-cheque')).toContainText(chequeNumber);
    await expect(treasury.locator('tr[data-code="A-0001"] [data-testid="run-employee-method"]')).toContainText(chequeNumber);
    expect((await readRun(treasury, runId)).status).toBe('PAGADA');

    // The bank's file holds the transfer employee only (UC-PRL-027): the cheque employee is not in it.
    const [download] = await Promise.all([treasury.waitForEvent('download'), treasury.getByTestId('lot-bank-file').click()]);
    const file = await readStream(await download.createReadStream());
    expect(file).not.toContain('A-0001');
    expect(file.trim().split('\n')).toHaveLength(transfers + 1);

    // The batch is now a paid one, with its bank, reference and the payment's two entries (NOM and PROV).
    await treasury.goto('/nomina/lotes?estado=PAGADO');
    const paid = treasury.getByTestId('batches').locator(`tr[data-number="${lotNumber}"]`);
    await expect(paid).toHaveAttribute('data-status', 'PAGADO');
    await expect(paid).toContainText(transferReference);
    await expect(paid.getByTestId('batch-entry')).toContainText('PL-');
    await expect(paid.getByTestId('batch-provision')).toContainText('PL-');
    await expect(paid.getByTestId('batch-pay')).toHaveCount(0);
  });

  test('TC-PRL-028-04 the pay slip shows the method and, for a cheque, its number', async () => {
    const { finance } = people;
    // The run was returned once, so its first lot reads "Anulado": the slips are those of the lot that was paid.
    const lot = (await readRun(finance, runId)).lots.find((item) => item.status === 'PAGADO')!;
    await finance.goto(`/nomina/planillas/${runId}/boletas?lote=${lot.id}`);
    const cheque = finance.locator('article[data-code="A-0001"]');
    await expect(cheque.getByTestId('payslip-method')).toContainText('Cheque');
    await expect(cheque.getByTestId('payslip-method')).toContainText(chequeNumber);
    const transfer = finance.getByTestId('payslip').filter({ hasNotText: 'A-0001' }).first();
    await expect(transfer.getByTestId('payslip-method')).toContainText('Transferencia');
  });
});

// T-PRL P2 (BR-PRL-021): a file paid in two halves. March 2026 is a month no other spec opens (the demo's third file, A-0002, hired on
// 2026-03-02 at Q6,000.00 and paid by transfer with verified details, is in it too). The spec's own file earns Q10,000.00, so its
// advance is Q5,000.00; the first fortnight stays open (an advance reads no novelty). One run after the other: the advance, its
// refused settlement while unpaid, its payment, a negative net, the settlement and the void the settlement bars.
const ADVANCE_MONTH = '2026-03';
test.describe.serial('UC-PRL-017, UC-PRL-026, UC-PRL-029, UC-PRL-050 The fortnight advance and its settlement (T-PRL P2)', () => {
  const people = {} as { hr: Page; operations: Page; contador: Page; finance: Page; treasury: Page };
  let employeeId = '';
  let fileId = '';
  let fileCode = '';
  let advanceId = '';
  let advanceLot = '';
  let settlementId = '';
  /** The month's first fortnight and the month itself: the periods whose personnel control each run needs confirmed (BR-PRL-076). */
  let fortnightPeriod = '';
  let monthPeriod = '';

  /** "Preparar planilla" for the month's settlement of the files advanced in its first fortnight. */
  async function openSettlementDialog(): Promise<Locator> {
    await confirmControl(people.hr, monthPeriod, 'MENSUAL_ANTICIPO');
    await people.hr.goto('/nomina/planillas');
    await people.hr.getByTestId('prepare-run').click();
    const dialog = people.hr.getByRole('dialog');
    await choosePeriod(people.hr, dialog, ADVANCE_MONTH);
    await expect(dialog.getByTestId('run-frequency')).toBeVisible();
    await choose(people.hr, dialog.getByTestId('run-frequency'), 'Mensual con anticipo quincenal');
    return dialog;
  }

  test.beforeAll(async ({ browser }) => {
    test.setTimeout(180_000);
    people.hr = await personPage(browser, USERS.hr);
    people.operations = await personPage(browser, USERS.operations);
    people.contador = await personPage(browser, USERS.contador);
    people.finance = await personPage(browser, USERS.finance);
    people.treasury = await personPage(browser, USERS.treasury);
    employeeId = await createVerifiedEmployee(browser, `Administrador anticipo e2e ${Date.now()}`);
    fileCode = freshEmployeeCode();
    fileId = (await openFile(people.hr, employeeId, fileCode, '2026-01-15', 'MENSUAL_ANTICIPO', 1_000_000)).id;
    fortnightPeriod = await openedPeriod(people.hr, ADVANCE_MONTH, 'Q1');
    monthPeriod = await validatedPeriod(people, ADVANCE_MONTH, 'MES');
  });

  test.afterAll(async ({ browser }) => {
    try {
      // The settlement first: an advance's payment is not voided while a live settlement nets it (PRL_ADVANCE_SETTLED).
      if (settlementId) await undoRun(people, settlementId);
      if (advanceId) await undoRun(people, advanceId);
    } finally {
      await retire(browser, people.hr, fileId || null, employeeId || null);
      for (const person of Object.values(people)) await person.context().close();
    }
  });

  test('TC-PRL-017-18 HR prepares the advance on the first fortnight and sends it through its flow', async () => {
    const { hr, contador, finance } = people;
    await confirmControl(hr, fortnightPeriod, 'MENSUAL_ANTICIPO');
    await hr.goto('/nomina/planillas');
    await hr.getByTestId('prepare-run').click();
    const dialog = hr.getByRole('dialog');
    // The advance takes the month's first fortnight, validated or not; the month's frequency is not asked for it.
    await choose(hr, dialog.getByTestId('run-kind'), 'Anticipo quincenal');
    await expect(dialog.getByTestId('advance-hint')).toBeVisible();
    await expect(dialog.getByTestId('run-frequency')).toHaveCount(0);
    await choosePeriod(hr, dialog, ADVANCE_MONTH);
    await dialog.getByTestId('save-run').click();
    await expect(hr).toHaveURL(/\/nomina\/planillas\/[0-9a-f-]{36}$/);
    advanceId = hr.url().split('/').pop()!;
    await expect(hr.getByTestId('run-status')).toContainText('Borrador');
    await expect(hr.getByTestId('run-is-advance')).toBeVisible();
    // No entry of its own, and nobody validated novedades for it.
    await expect(hr.getByTestId('run-entry')).toHaveCount(0);
    await expect(hr.getByTestId('run-entry-advance')).toBeVisible();
    await expect(hr.getByTestId('run-approval')).not.toContainText('Validó las novedades');
    // One line per advanced file: half of the file's salary.
    const row = hr.locator(`tr[data-testid="run-employee"][data-code="${fileCode}"]`);
    await row.getByTestId('toggle-lines').click();
    await expect(hr.locator('tr[data-testid="run-line"][data-concept="ANTICIPO"]')).toContainText('5,000.00');

    // RUN-2: the cut names the bank treasury pays from (BAC, below) and the preparer seals the load before sending it.
    let run = await sealedAdvance(hr, await readRun(hr, advanceId), await advanceBankId(finance));
    run = await runStep(hr, run, 'submit');
    run = await runStep(contador, run, 'review');
    await runStep(finance, run, 'approve');
    // An approved advance opens its lot at the approval (RUN-1); nothing is closed.
    await contador.goto(`/nomina/planillas/${advanceId}`);
    await expect(contador.getByTestId('run-status')).toContainText('Autorizada');
    await expect(contador.getByTestId('close-run')).toHaveCount(0);
    await expect(contador.getByTestId('run-lot')).toHaveCount(1);
    advanceLot = (await readRun(contador, advanceId)).lots[0].number;
  });

  test('TC-PRL-017-19 the settlement waits until the advance is paid', async () => {
    const dialog = await openSettlementDialog();
    await dialog.getByTestId('save-run').click();
    await expect(dialog.getByTestId('prepare-run-error')).toContainText('anticipo quincenal del mes aún no está pagado');
    await dialog.getByRole('button', { name: 'Cancelar' }).click();
  });

  test('TC-PRL-026-12 TC-PRL-050-10 treasury pays the approved advance from the batches list: one transfer, no cheque', async () => {
    const { treasury } = people;
    await treasury.goto('/nomina/lotes');
    const batch = treasury.getByTestId('batches').locator(`tr[data-number="${advanceLot}"]`);
    await expect(batch).toHaveAttribute('data-status', 'POR_PAGAR');
    await expect(batch).toContainText('Anticipo quincenal');
    await expect(batch.getByTestId('batch-cheques')).toContainText('(0)');
    await batch.getByTestId('batch-pay').click();
    await expect(treasury).toHaveURL(new RegExp(`/nomina/planillas/${advanceId}$`));
    await expect(treasury.getByTestId('run-status')).toContainText('Autorizada');
    await treasury.getByTestId('pay-lot').click();
    const dialog = treasury.getByRole('dialog');
    await expect(dialog.getByTestId('pay-advance-note')).toBeVisible();
    await expect(dialog.getByTestId('pay-cheque')).toHaveCount(0);
    await dialog.getByTestId('pay-bank').locator('mat-form-field').click();
    await treasury.getByRole('option', { name: /BAC Monetaria quetzales/ }).click();
    await dialog.getByTestId('pay-reference').locator('input').fill(`AN-${Date.now()}`);
    await dialog.getByTestId('save-pay').click();
    await expect(treasury.getByRole('dialog')).toHaveCount(0);
    await expect(treasury.getByTestId('run-status')).toContainText('Pagada');
    await expect(treasury.getByTestId('lot-payslips')).toHaveCount(0);
    expect((await readRun(treasury, advanceId)).status).toBe('PAGADA');

    await treasury.goto('/nomina/lotes?estado=PAGADO');
    const paid = treasury.getByTestId('batches').locator(`tr[data-number="${advanceLot}"]`);
    await expect(paid).toHaveAttribute('data-status', 'PAGADO');
    await expect(paid.getByTestId('batch-entry')).toContainText('EG-');
  });

  // T-PRL P3 (BR-PRL-042): the case needs a pay change dated in the advance's month after the advance has passed `BORRADOR`, and a
  // change dated in a month with a run past `BORRADOR` takes effect from the next month (UC-PRL-051 A2), so the settlement of March
  // can no longer be made to read a lower salary or a fee from the screen. The refusal itself, with the files named, is the API's
  // TC-PRL-017-20 (`PRL_NET_NEGATIVE`, backend tests); the stage's report says so.
  test.fixme('TC-PRL-017-20 a settlement whose net would be negative is refused, naming the file', async () => {
    const dialog = await openSettlementDialog();
    await dialog.getByTestId('save-run').click();
    await expect(dialog.getByTestId('prepare-run-error')).toContainText('El líquido sería negativo');
    await expect(dialog.getByTestId('prepare-run-error')).toContainText(fileCode);
    await dialog.getByRole('button', { name: 'Cancelar' }).click();
  });

  test('TC-PRL-017-18 the settlement nets the advance and provisions at the exact fractions', async () => {
    const { hr } = people;
    const dialog = await openSettlementDialog();
    await dialog.getByTestId('save-run').click();
    await expect(hr).toHaveURL(/\/nomina\/planillas\/[0-9a-f-]{36}$/);
    settlementId = hr.url().split('/').pop()!;
    await expect(hr.getByTestId('run-status')).toContainText('Borrador');
    await expect(hr.getByTestId('run-advance-netted')).toBeVisible();
    await hr.locator(`tr[data-testid="run-employee"][data-code="${fileCode}"]`).getByTestId('toggle-lines').click();
    // The advance is a deduction of the settlement: Q5,000.00, half of Q10,000.00.
    await expect(hr.locator('tr[data-concept="ANTICIPO_APLICADO"]')).toContainText('5,000.00');
    await expect(hr.locator('tr[data-concept="ANTICIPO_APLICADO"]')).toContainText('descuento');
    // V270's fractions of a Q10,000.00 salary: aguinaldo and Bono 14 at 1/12, severance at 1/12 plus 1/72, vacation at 1/24.
    await expect(hr.locator('tr[data-concept="PROVISION_AGUINALDO"]')).toContainText('833.33');
    await expect(hr.locator('tr[data-concept="PROVISION_BONO14"]')).toContainText('833.33');
    await expect(hr.locator('tr[data-concept="PROVISION_SEVERANCE"]')).toContainText('972.22');
    await expect(hr.locator('tr[data-concept="PROVISION_VACATION"]')).toContainText('416.67');
    // The preview is grouped by business line and cost centre, each pair netting to 0 (BR-PRL-041) and the advance credited.
    const pairs = hr.getByTestId('entry-pair');
    expect(await pairs.count()).toBeGreaterThan(0);
    for (const pair of await pairs.all()) await expect(pair).toHaveAttribute('data-balanced', 'true');
    await expect(hr.getByTestId('run-entry').locator('tr[data-role="PAYROLL_ADVANCES"]').first()).toBeVisible();
  });

  test('TC-PRL-029-05 the advance payment is not voided while the settlement nets it', async () => {
    const { finance } = people;
    await finance.goto(`/nomina/planillas/${advanceId}`);
    await expect(finance.getByTestId('run-status')).toContainText('Pagada');
    await finance.getByTestId('void-lot-payment').click();
    const dialog = finance.getByRole('dialog');
    await dialog.getByRole('textbox').fill('Prueba e2e');
    await dialog.getByRole('button', { name: 'Anular pago', exact: true }).click();
    await expect(dialog.getByRole('alert')).toContainText('liquidación del mes');
    await dialog.getByRole('button', { name: 'Cancelar' }).click();
    expect((await readRun(finance, advanceId)).status).toBe('PAGADA');
  });
});

async function readStream(stream: NodeJS.ReadableStream | null): Promise<string> {
  if (!stream) return '';
  const chunks: Buffer[] = [];
  for await (const chunk of stream) chunks.push(Buffer.from(chunk as Buffer));
  return Buffer.concat(chunks).toString('utf-8');
}
