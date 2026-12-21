import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { ConsoleErrors } from './support/console';
import { choose } from './support/inventory';
import {
  type RunJson,
  advanceBankId,
  createVerifiedEmployee,
  freshEmployeeCode,
  openFile,
  payLot,
  prepareRun,
  readRun,
  retire,
  runStep,
  validatedPeriod
} from './support/payroll';
import { confirmDialog } from './support/purchase-orders';
import { USERS } from './support/session';
import { personPage } from './support/suppliers';

// RUN-1 (V338:Q5, Q6): a held case and the payment lot, on screen (UC-PRL-074..080, UC-PRL-022 TC-29, UC-REP-004 TC-19..23). One run of
// February 2026 (a month no other spec opens as a monthly period) with two employees of the spec's own: Gerencia (FIN_GER) holds the
// first out of the reviewed run with a note, takes the mark back and holds it again, then authorizes the run; the accountant (CONTADOR)
// answers the case from "Autorizaciones"; another holder of `payroll.approve` (ADMIN: neither the one who marked and sent it, the
// reviewer nor the answerer, BR-PRL-053) releases it and the employee joins the lot still to pay (or a complementary lot (its own `LOT-…` number) when it was paid), which treasury
// sees on "Por atender". A run with a released case cannot be voided (`PRL_CASES_OPEN`): the run stays authorized, its month is this spec's alone, and the e2e stack is fresh
// for each run (`scripts/e2e.sh`). RRHH prepares, OPE_JEF validates the period's novedades, CONTADOR reviews, FIN_GER authorizes.
const MONTH = '2026-02';

test.describe.serial('UC-PRL-074..080 Held cases and the lot', () => {
  const people = {} as { hr: Page; operations: Page; contador: Page; finance: Page; admin: Page; treasury: Page };
  const employees: { employeeId: string; fileId: string; code: string }[] = [];
  let runId = '';
  let lotNumber = '';
  let complementary = '';
  let held: { employeeId: string; fileId: string; code: string };
  let kept: { employeeId: string; fileId: string; code: string };

  test.beforeAll(async ({ browser }) => {
    test.setTimeout(180_000);
    people.hr = await personPage(browser, USERS.hr);
    people.operations = await personPage(browser, USERS.operations);
    people.contador = await personPage(browser, USERS.contador);
    people.finance = await personPage(browser, USERS.finance);
    people.admin = await personPage(browser, USERS.admin);
    people.treasury = await personPage(browser, USERS.treasury);
    for (const suffix of ['A', 'B']) {
      const employeeId = await createVerifiedEmployee(browser, `Administrador caso retenido e2e ${suffix} ${Date.now()}`);
      const code = `${freshEmployeeCode()}-${suffix}`;
      const file = await openFile(people.hr, employeeId, code, '2025-06-01', 'MENSUAL', 450000, '2026-01-01');
      employees.push({ employeeId, fileId: file.id, code });
    }
    [held, kept] = employees;
    const period = await validatedPeriod(people, MONTH, 'MES');
    let run = await prepareRun(people.hr, period, 'MENSUAL');
    runId = run.id;
    run = await runStep(people.hr, run, 'submit');
    await runStep(people.contador, run, 'review');
  });

  test.afterAll(async ({ browser }) => {
    try {
      for (const employee of employees) {
        await retire(browser, people.hr, employee.fileId, employee.employeeId).catch(() => undefined);
      }
    } finally {
      for (const person of Object.values(people)) await person.context().close();
    }
  });

  test('TC-PRL-075-05 Gerencia holds an employee of the reviewed run with a note, takes it back and holds it again', async () => {
    const { finance } = people;
    await finance.goto(`/nomina/planillas/${runId}`);
    await expect(finance.getByTestId('run-status')).toContainText('Validada');
    const row = finance.locator(`tr[data-testid="run-employee"][data-code="${held.code}"]`);
    await row.getByTestId('hold-employee').click();
    // A note of 3 to 400 characters is asked for.
    await confirmDialog(finance, 'Retener', 'Sueldo en duda: pidió un ajuste que no consta');
    await expect(row.getByTestId('employee-held')).toBeVisible();
    const cases = finance.getByTestId('run-cases-section');
    const marked = cases.locator(`tr[data-testid="case-row"][data-code="${held.code}"]`);
    await expect(marked).toHaveAttribute('data-stage', 'MARCADA');
    await expect(marked.getByTestId('case-note')).toContainText('Sueldo en duda');

    // The mark is taken back before the approval, the employee is paid with the others (UC-PRL-076).
    await marked.getByTestId('case-remove').click();
    await confirmDialog(finance, 'Quitar');
    await expect(row.getByTestId('employee-held')).toHaveCount(0);
    await expect(finance.getByTestId('run-cases-section')).toHaveCount(0);

    await row.getByTestId('hold-employee').click();
    await confirmDialog(finance, 'Retener', 'Sueldo en duda: pidió un ajuste que no consta');
    await expect(row.getByTestId('employee-held')).toBeVisible();
    // Only one of the two is held: the other has its button still.
    await expect(finance.locator(`tr[data-testid="run-employee"][data-code="${kept.code}"]`).getByTestId('hold-employee')).toBeVisible();
  });

  test('TC-PRL-022-29 TC-PRL-074-04 the approval opens the lot with the others and sends the case to the accountant', async () => {
    const { finance, treasury } = people;
    await finance.goto(`/nomina/planillas/${runId}`);
    await finance.getByTestId('approve-run').click();
    await confirmDialog(finance, 'Autorizar');
    await expect(finance.getByTestId('run-status')).toContainText('Autorizada');
    const lots = finance.getByTestId('run-lot');
    await expect(lots).toHaveCount(1);
    await expect(lots.first()).toHaveAttribute('data-status', 'POR_PAGAR');
    lotNumber = (await lots.first().getByTestId('lot-link').textContent())?.trim() ?? '';
    // The held employee is in the cases section as "En contabilidad", no longer taken back.
    const marked = finance.getByTestId('run-cases-section').locator(`tr[data-testid="case-row"][data-code="${held.code}"]`);
    await expect(marked).toHaveAttribute('data-stage', 'CONTABILIDAD');
    await expect(marked.getByTestId('case-remove')).toHaveCount(0);

    // Treasury opens the lot: the kept employee with her method and masked account, the held one out of it (UC-PRL-074).
    await treasury.goto(`/nomina/planillas/${runId}`);
    await treasury.getByTestId('lot-link').first().click();
    await expect(treasury).toHaveURL(/\/nomina\/lotes\/[0-9a-f-]{36}$/);
    await expect(treasury.getByTestId('lot-status')).toContainText('Por pagar');
    const line = treasury.locator(`tr[data-testid="lot-line"][data-code="${kept.code}"]`);
    await expect(line).toBeVisible();
    await expect(line.getByTestId('lot-line-method')).toContainText('Transferencia');
    await expect(line.getByTestId('lot-line-account')).toHaveText(/\*+\d{4}/);
    await expect(treasury.locator(`tr[data-testid="lot-line"][data-code="${held.code}"]`)).toHaveCount(0);
    expect((await readRun(treasury, runId)).lots).toHaveLength(1);
  });

  test('TC-PRL-080-04 TC-REP-004-20 the accountant finds the case to answer and answers it', async () => {
    const { contador } = people;
    const pending = (await (await contador.request.get('/api/v1/reports/pending')).json()) as { lines: { kind: string; count: number }[] };
    expect(pending.lines.find((line) => line.kind === 'PAYROLL_HELD_CASE')?.count ?? 0).toBeGreaterThanOrEqual(1);

    await contador.goto('/nomina/autorizaciones');
    const row = contador.getByTestId('tray-cases').locator(`tr[data-testid="case-row"][data-code="${held.code}"]`);
    await expect(row).toHaveAttribute('data-stage', 'CONTABILIDAD');
    await row.getByTestId('case-answer').click();
    const dialog = contador.getByRole('dialog');
    await expect(dialog.getByTestId('answer-held-note')).toContainText('Sueldo en duda');
    await choose(contador, dialog.getByTestId('answer-outcome'), 'Confirmar el pago');
    await dialog.getByTestId('answer-note').locator('textarea').fill('El sueldo consta en el expediente y en el cambio de pago aprobado');
    await dialog.getByTestId('confirm-answer').click();
    await expect(contador.getByRole('dialog')).toHaveCount(0);
    // The case moved to Gerencia, so it leaves the accountant's tray (the next test finds it in Gerencia's).
    await expect(row).toHaveCount(0);
  });

  test('TC-PRL-094-10 Gerencia reads the payment control while the case is open: the lot to pay, the held employee marked', async () => {
    const { finance } = people;
    const errors = new ConsoleErrors();
    errors.watch(finance);
    await finance.goto(`/nomina/reportes?informe=PAYMENT_CONTROL&planilla=${runId}`);
    // Nothing is paid yet, so the run is on its way: pending payment (or partial, while a case is open).
    await expect(finance.getByTestId('control-state')).toHaveAttribute('data-state', /^(PENDING_PAYMENT|PARTIAL_PAYMENT)$/);
    await expect(finance.getByTestId('control-run-number')).toBeVisible();
    // The lot with no payment reference yet, and the people who prepared, reviewed and authorized the run.
    const lot = finance.locator(`tr[data-testid="control-lot"][data-number="${lotNumber}"]`);
    await expect(lot).toHaveAttribute('data-status', 'POR_PAGAR');
    await expect(lot.getByTestId('control-lot-reference')).toHaveText('—');
    await expect(finance.getByTestId('control-people')).toContainText('Autorizó');
    // The kept employee is in the lot: authorised, batched equal, nothing posted; the held one is marked as held, with her case listed.
    const keptRow = finance.locator(`tr[data-testid="control-employee"][data-code="${kept.code}"]`);
    await expect(keptRow.getByTestId('control-authorised')).toHaveText(/\S/);
    expect(await keptRow.getByTestId('control-batched').textContent()).toBe(await keptRow.getByTestId('control-authorised').textContent());
    await expect(keptRow.getByTestId('control-mark')).toHaveText('Por pagar');
    const heldRow = finance.locator(`tr[data-testid="control-employee"][data-code="${held.code}"]`);
    await expect(heldRow.getByTestId('control-mark')).toHaveText('Retenido');
    const heldCase = finance.locator(`tr[data-testid="control-case"][data-code="${held.code}"]`);
    await expect(heldCase).toHaveAttribute('data-stage', 'GERENCIA');
    await expect(finance.getByTestId('control-total')).toBeVisible();
    expect(errors.messages, 'the page logs no console error').toEqual([]);
  });

  test('TC-PRL-078-08 TC-REP-004-21 Gerencia finds the answered case in "Por atender" and releases it into the lot', async () => {
    const { admin, treasury } = people;
    await admin.goto('/por-atender');
    const line = admin.getByTestId('pending').locator('li[data-kind="PAYROLL_HELD_CASE"]');
    await expect(line.getByTestId('pending-link')).toHaveText('Casos retenidos');
    await line.getByTestId('pending-link').click();
    await expect(admin).toHaveURL(/\/nomina\/casos$/);
    const row = admin.locator(`tr[data-testid="case-row"][data-code="${held.code}"]`);
    await expect(row).toHaveAttribute('data-stage', 'GERENCIA');
    await row.getByTestId('case-release').click();
    await confirmDialog(admin, 'Liberar');
    await expect(row).toHaveAttribute('data-stage', 'RESUELTA');
    // The first lot is still to pay, so the released employee joins it (TC-PRL-078-02); a complementary lot is for a lot already paid.
    const run: RunJson = await readRun(treasury, runId);
    expect(run.lots).toHaveLength(1);
    expect(run.lots[0].number).toBe(lotNumber);
    complementary = lotNumber;
    await expect(row.getByTestId('case-lot')).toContainText(complementary);

    // "Lotes de nómina" lists the lot waiting and names her among the cases it pays.
    await treasury.goto('/nomina/lotes?estado=POR_PAGAR');
    await expect(treasury.locator(`tr[data-testid="batch-row"][data-number="${complementary}"]`).getByTestId('batch-cases')).toContainText(
      held.code
    );
  });

  test('TC-REP-004-23 treasury sees "Lotes por pagar" on "Por atender", which opens the lots waiting', async () => {
    const { treasury } = people;
    await treasury.goto('/por-atender');
    const line = treasury.getByTestId('pending').locator('li[data-kind="PAYROLL_LOT_TO_PAY"]');
    await expect(line.getByTestId('pending-link')).toHaveText('Lotes por pagar');
    await line.getByTestId('pending-link').click();
    await expect(treasury).toHaveURL(/\/nomina\/lotes\?estado=POR_PAGAR/);
    await expect(treasury.locator(`tr[data-testid="batch-row"][data-number="${lotNumber}"]`)).toHaveAttribute('data-status', 'POR_PAGAR');
    await expect(treasury.locator(`tr[data-testid="batch-row"][data-number="${complementary}"]`)).toHaveAttribute(
      'data-status',
      'POR_PAGAR'
    );
  });

  test('TC-PRL-094-10 the paid lot is reconciled: its reference, the entries and a difference of zero', async () => {
    const { treasury, finance } = people;
    const errors = new ConsoleErrors();
    errors.watch(finance);
    let run: RunJson = await readRun(treasury, runId);
    const lot = run.lots[0];
    const reference = `TR-E2E-${Date.now()}`;
    await payLot(treasury, runId, lot.id, await advanceBankId(treasury), { reference });
    try {
      await finance.goto(`/nomina/reportes?informe=PAYMENT_CONTROL&planilla=${runId}`);
      await expect(finance.getByTestId('control-state')).toHaveAttribute('data-state', 'PAID');
      const row = finance.locator(`tr[data-testid="control-lot"][data-number="${lotNumber}"]`);
      await expect(row).toHaveAttribute('data-status', 'PAGADO');
      await expect(row.getByTestId('control-lot-reference')).toHaveText(reference);
      for (const employee of [held, kept]) {
        const line = finance.locator(`tr[data-testid="control-employee"][data-code="${employee.code}"]`);
        await expect(line.getByTestId('control-mark')).toHaveText('Conciliado');
        expect(await line.getByTestId('control-posted').textContent()).toBe(await line.getByTestId('control-authorised').textContent());
      }
      expect(await finance.getByTestId('control-total-posted').textContent()).toBe(
        await finance.getByTestId('control-total-authorised').textContent()
      );
      await expect(finance.getByTestId('control-total-difference')).toContainText('0.00');
      expect(errors.messages, 'the page logs no console error').toEqual([]);
    } finally {
      // The payment is voided by someone other than the payer (treasury paid it), so the stack goes back to an unpaid lot.
      run = await readRun(finance, runId);
      await finance.request.post(`/api/v1/payroll/runs/${runId}/payment/void?lotId=${lot.id}`, {
        headers: await headers(finance, { 'If-Match': `"${run.version}"` }),
        data: { reason: 'Prueba e2e' }
      });
    }
  });
});
