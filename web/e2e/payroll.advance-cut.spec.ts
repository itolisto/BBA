import { type Locator, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { choose } from './support/inventory';
import {
  type RunJson,
  confirmControl,
  createVerifiedEmployee,
  freshEmployeeCode,
  openFile,
  openedPeriod,
  prepareRun,
  readRun,
  retire,
  verifyEveryBank
} from './support/payroll';
import { checkOnScreen } from './support/operator';
import { confirmDialog } from './support/purchase-orders';
import { USERS } from './support/session';
import { personPage } from './support/suppliers';
import { type MovementJson, movementOf, recordBaja } from './support/movements';

// RUN-2 (V338:Q13, UC-PRL-081, UC-PRL-083): the advance's cut and its recall, on screen. July 2026 is a month no other spec runs a payroll for
// (the first fortnight's period stays open: an advance reads no novelty). The spec's four files earn Q10,000.00 each (hired before the
// year, so they earn the whole month: Q5,000.00 to the 15th and Q10,000.00 to the month's end). Human resources prepares the advance and
// edits its cut: human resources, the usual preparer, holds neither `account.read` nor `bank.read`, and picks the account and the bank
// from the payroll's own lookup (UC-PRL-085, `payroll.prepare`). One run after the other.
const MONTH = '2026-07';

/**
 * Opens a select and picks the option [name]. The select itself is clicked, not its form field: the field of the account and the bank
 * includes the hint below the box, so the middle of the field is not on the select.
 */
async function pick(page: Page, select: Locator, name: RegExp): Promise<void> {
  await select.locator('mat-select').click();
  await page.getByRole('option', { name }).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
}

test.describe.serial("UC-PRL-081, UC-PRL-083 The advance's cut and its recall (RUN-2)", () => {
  const people = {} as { hr: Page };
  const files: { employeeId: string; fileId: string; code: string }[] = [];
  let runId = '';
  let periodId = '';
  let bajaId = '';

  const panel = () => people.hr.getByTestId('advance-cut');
  const row = (code: string): Locator => panel().locator(`tr[data-testid="cut-row"][data-code="${code}"]`);

  test.beforeAll(async ({ browser }) => {
    test.setTimeout(240_000);
    people.hr = await personPage(browser, USERS.hr);
    for (const suffix of ['A', 'B', 'C', 'D']) {
      const employeeId = await createVerifiedEmployee(browser, `Administrador corte anticipo e2e ${suffix} ${Date.now()}`);
      const code = `${freshEmployeeCode()}-${suffix}`;
      const file = await openFile(people.hr, employeeId, code, '2025-06-01', 'MENSUAL_ANTICIPO', 1_000_000, '2026-01-01');
      files.push({ employeeId, fileId: file.id, code });
    }
    const period = await openedPeriod(people.hr, MONTH, 'Q1');
    periodId = period;
    runId = (await prepareRun(people.hr, period, 'MENSUAL_ANTICIPO', 'ANTICIPO')).id;
  });

  test.afterAll(async ({ browser }) => {
    try {
      if (runId) {
        const { hr } = people;
        let run: RunJson = await readRun(hr, runId);
        if (run.status === 'EN_REVISION' || run.status === 'VALIDADA') {
          await hr.request.post(`/api/v1/payroll/runs/${runId}/recall`, {
            headers: await headers(hr, { 'If-Match': `"${run.version}"` })
          });
          run = await readRun(hr, runId);
        }
        if (run.status === 'BORRADOR') {
          await hr.request.post(`/api/v1/payroll/runs/${runId}/discard`, {
            headers: await headers(hr, { 'If-Match': `"${run.version}"` })
          });
        }
      }
      // The Baja the movements test registered is withdrawn, the run being a draft or gone.
      if (bajaId) {
        const baja: MovementJson = await movementOf(people.hr, bajaId);
        if (baja.status === 'REGISTRADA') {
          await people.hr.request.post(`/api/v1/payroll/movements/${bajaId}/withdraw`, {
            headers: await headers(people.hr, { 'If-Match': `"${baja.version}"` }),
            data: { reason: 'Prueba e2e' }
          });
        }
      }
    } finally {
      for (const file of files) await retire(browser, people.hr, file.fileId, file.employeeId);
      for (const person of Object.values(people)) await person.context().close();
    }
  });

  test('TC-PRL-081-08 the preparer sets a rule of each mode, the account, the bank and the confirmations and sees the amounts and the marks', async () => {
    test.setTimeout(120_000);
    const { hr } = people;
    const [general, percentage, fixed, omitted] = files.map((file) => file.code);
    await hr.goto(`/nomina/planillas/${runId}`);
    await expect(hr.getByTestId('run-status')).toContainText('Borrador');
    await expect(panel()).toBeVisible();
    // A new advance comes with the general rate of 50 % on every file, the role's account and no bank, and nothing is sent yet.
    await expect(panel().getByTestId('cut-general-rate').locator('input')).toHaveValue('50');
    await expect(row(general).getByTestId('cut-amount')).toContainText('5,000.00');
    await expect(row(general).getByTestId('cut-earned')).toContainText('5,000.00');
    await expect(row(general).getByTestId('cut-ceiling')).toContainText('10,000.00');
    await expect(panel().getByTestId('cut-seal')).toHaveAttribute('data-state', 'NONE');
    await expect(hr.getByTestId('submit-run').locator('button')).toBeDisabled();
    await expect(hr.getByTestId('submit-hint')).toBeVisible();

    // The general rate moves the files that follow it.
    await panel().getByTestId('cut-general-rate').locator('input').fill('40');
    await expect(row(general).getByTestId('cut-amount')).toContainText('4,000.00');
    // A rule of each mode.
    await choose(hr, row(percentage).getByTestId('cut-mode'), 'Porcentaje propio');
    await row(percentage).getByTestId('cut-rate').locator('input').fill('20');
    await expect(row(percentage).getByTestId('cut-amount')).toContainText('2,000.00');
    await choose(hr, row(fixed).getByTestId('cut-mode'), 'Monto fijo');
    await row(fixed).getByTestId('cut-amount-input').locator('input').fill('7000');
    await expect(row(fixed).getByTestId('cut-amount')).toContainText('7,000.00');
    // Above what the file earns to the 15th (Q5,000.00) the amount is marked as an excess; above the month's end (Q10,000.00), as over the ceiling.
    await expect(row(fixed).getByTestId('cut-excess')).toBeVisible();
    await expect(row(fixed).getByTestId('cut-over-ceiling')).toHaveCount(0);
    await row(fixed).getByTestId('cut-amount-input').locator('input').fill('10000.01');
    await expect(row(fixed).getByTestId('cut-over-ceiling')).toBeVisible();
    await row(fixed).getByTestId('cut-amount-input').locator('input').fill('7000');
    await expect(row(fixed).getByTestId('cut-over-ceiling')).toHaveCount(0);
    await expect(row(general).getByTestId('cut-excess')).toHaveCount(0);
    await choose(hr, row(omitted).getByTestId('cut-mode'), 'Omitir');
    await row(omitted).getByTestId('cut-note').locator('input').fill('Licencia sin goce de sueldo');
    await expect(row(omitted).getByTestId('cut-amount')).toContainText('0.00');

    // The account (the role's, pre-chosen) and the bank, the excess and the month confirmed.
    await expect(panel().getByTestId('cut-account')).toContainText('112040113');
    await pick(hr, panel().getByTestId('cut-account'), /^112040113/);
    await pick(hr, panel().getByTestId('cut-bank'), /BAC Monetaria quetzales · .+ · \*\*\*\*.{4}/);
    await panel().getByTestId('cut-excess-confirm').getByRole('checkbox').check();
    await panel().getByTestId('cut-month-confirm').getByRole('checkbox').check();
    // Unsaved edits: the load cannot be confirmed.
    await expect(panel().getByTestId('cut-confirm-load').locator('button')).toBeDisabled();
    await expect(panel().getByTestId('cut-dirty')).toBeVisible();

    await panel().getByTestId('cut-save').click();
    await expect(panel().getByTestId('cut-dirty')).toHaveCount(0);
    await expect(panel().getByTestId('cut-confirm-load').locator('button')).toBeEnabled();
    // What the server holds is what the grid shows after the reload.
    await expect(row(general).getByTestId('cut-amount')).toContainText('4,000.00');
    await expect(row(percentage).getByTestId('cut-mode-text')).toHaveCount(0);
    await expect(row(percentage).getByTestId('cut-rate').locator('input')).toHaveValue('20');
    await expect(row(fixed).getByTestId('cut-excess')).toBeVisible();
    const saved = await readRun(hr, runId);
    expect(saved.advance?.generalRateBp).toBe(4000);
    expect(saved.advance?.monthConfirmed).toBe(true);
    expect(saved.advance?.excessConfirmed).toBe(true);
    expect(saved.bankAccountId).toBeTruthy();
    const modes = Object.fromEntries((saved.advance?.employees ?? []).map((line) => [line.employeeCode, line.mode]));
    expect([modes[general], modes[percentage], modes[fixed], modes[omitted]]).toEqual(['GENERAL', 'PORCENTAJE', 'MONTO', 'OMITIR']);

    // Sending waits for the load, sealed by the person sending it.
    await expect(panel().getByTestId('cut-seal')).toHaveAttribute('data-state', 'NONE');
    await expect(hr.getByTestId('submit-run').locator('button')).toBeDisabled();
    await panel().getByTestId('cut-confirm-load').click();
    await expect(panel().getByTestId('cut-seal')).toHaveAttribute('data-state', 'MINE');
    await expect(hr.getByTestId('submit-hint')).toHaveCount(0);
    // The seal is not enough: an advance is also sent with the operator's check of its report (UC-PRL-092; the full gate is on the run spec).
    await expect(hr.getByTestId('operator-hint')).toHaveAttribute('data-block', 'NO_REPORT');
    await expect(hr.getByTestId('submit-run').locator('button')).toBeDisabled();
    await checkOnScreen(hr);
    await expect(hr.getByTestId('submit-run').locator('button')).toBeEnabled();
  });

  test('TC-PRL-083-03 the preparer recalls the submitted advance and the run reads Borrador, its cut editable', async ({ browser }) => {
    test.setTimeout(120_000);
    const { hr } = people;
    await verifyEveryBank(browser);
    await hr.goto(`/nomina/planillas/${runId}`);
    await expect(hr.getByTestId('run-status')).toContainText('Borrador');
    await checkOnScreen(hr);
    await hr.getByTestId('submit-run').click();
    await confirmDialog(hr, 'Enviar');
    await expect(hr.getByTestId('run-status')).toContainText('En revisión');
    // A submitted advance shows its cut read-only, with the way back for its preparer.
    await expect(panel().getByTestId('cut-save')).toHaveCount(0);
    await expect(hr.getByTestId('recall-run')).toBeVisible();
    await hr.getByTestId('recall-run').click();
    await confirmDialog(hr, 'Retirar');
    await expect(hr.getByTestId('run-status')).toContainText('Borrador');
    await expect(hr.getByTestId('recall-run')).toHaveCount(0);
    await expect(panel().getByTestId('cut-save')).toBeVisible();
    await expect(panel().getByTestId('cut-seal')).toHaveAttribute('data-state', 'NONE');
    await expect(hr.getByTestId('submit-run').locator('button')).toBeDisabled();
    await expect(panel().getByTestId('cut-revisions')).toBeVisible();
    // The cut and its rules are kept.
    await expect(row(files[0].code).getByTestId('cut-amount')).toContainText('4,000.00');
    await expect(row(files[1].code).getByTestId('cut-rate').locator('input')).toHaveValue('20');
    expect((await readRun(hr, runId)).advance?.revisions).toBe(1);
  });

  test('TC-PRL-081-12 a movement registered after the cut refuses the send, and confirming the control again and the recompute on the draft clear it', async () => {
    test.setTimeout(120_000);
    const { hr } = people;
    // A Baja of the 15th for the file the cut omits: the advance keeps its line (an omitted one, Q0.00) and its figures are out of date.
    bajaId = (await recordBaja(hr, files[3].fileId, `${MONTH}-15`, 'Carta e2e anticipo')).id;
    await hr.goto(`/nomina/planillas/${runId}`);
    await expect(hr.getByTestId('run-status')).toContainText('Borrador');
    await panel().getByTestId('cut-confirm-load').click();
    await expect(panel().getByTestId('cut-seal')).toHaveAttribute('data-state', 'MINE');
    // V338 HR-2: the Control de personal gate replaced HR-1's `PRL_RUN_MOVEMENTS_CHANGED`: the Baja changed the fortnight's personnel. The
    // operator's report cannot be generated either (the same gate), so "Enviar" is closed on screen and the refusal is read over the API,
    // which answers it before it looks at the report.
    const current = await readRun(hr, runId);
    const refused = await hr.request.post(`/api/v1/payroll/runs/${runId}/submit`, {
      headers: await headers(hr, { 'If-Match': `"${current.version}"` }),
      data: { operatorReportId: crypto.randomUUID(), checked: true }
    });
    expect(refused.status()).toBe(409);
    expect(((await refused.json()) as { code: string }).code).toBe('PRL_PERSONNEL_NOT_CONFIRMED');
    await hr.reload();
    await expect(hr.getByTestId('run-status')).toContainText('Borrador');
    // The control is confirmed again (over the API, as the "Control de personal" screen does), then the draft's own "Recalcular" brings the
    // figures up to date and takes the seal off; sealed again, the advance is sent.
    await confirmControl(hr, periodId, 'MENSUAL_ANTICIPO');
    await hr.getByTestId('recompute-run').click();
    await confirmDialog(hr, 'Recalcular');
    await expect(panel().getByTestId('cut-seal')).toHaveAttribute('data-state', 'NONE');
    await panel().getByTestId('cut-confirm-load').click();
    await expect(panel().getByTestId('cut-seal')).toHaveAttribute('data-state', 'MINE');
    await checkOnScreen(hr);
    await hr.getByTestId('submit-run').click();
    await confirmDialog(hr, 'Enviar');
    await expect(hr.getByTestId('run-status')).toContainText('En revisión');
  });
});
