import { expect, test } from '@playwright/test';
import { headers } from './support/api';
import { choose } from './support/inventory';
import { openMenuEntry } from './support/menu';
import {
  approveChange,
  changesOf,
  createEmployee,
  freshEmployeeCode,
  labourFile,
  openFile,
  proposeChange,
  recordDocument,
  retire
} from './support/payroll';
import { confirmDialog, pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// The first company's three demo labour files (db/seeds/170_demo_payroll.sql, invented people): "G-0001", a guard of "Colaborador
// demo 1" at Q4,002.28, "A-0001", an assistant of "Colaborador demo 2" at Q5,500.00, and "A-0002", an analyst of "Colaborador demo 4"
// at Q6,000.00 paid in two halves. A file and its salaries are never deleted
// (BR-PRL-019, BR-PRL-020), so a spec that changes one registers its own employee and file, and terminates the file and deactivates
// the employee in `finally`; it never touches the demo files.

test.describe('UC-PRL-003..009 Labour files', () => {
  test('TC-PRL-004-04 The list on screen', async ({ page }) => {
    await signIn(page, USERS.hr);
    await openMenuEntry(page, 'labour-files');
    await expect(page.getByRole('heading', { name: 'Expedientes', level: 1 })).toBeVisible();
    const rows = page.getByTestId('labour-files').locator('tbody tr');
    const guard = rows.filter({ hasText: 'G-0001' });
    await expect(guard).toContainText('Colaborador demo 1');
    await expect(guard.getByTestId('file-salary')).toHaveText('4,002.28');
    await expect(rows.filter({ hasText: 'A-0001' }).getByTestId('file-salary')).toHaveText('5,500.00');
    // T-PRL P2: the demo's third file is paid in two halves (seed 170).
    await expect(rows.filter({ hasText: 'A-0002' })).toContainText('Mensual con anticipo quincenal');
    await expect(rows.filter({ hasText: 'A-0002' }).getByTestId('file-salary')).toHaveText('6,000.00');

    await page.getByLabel('Buscar por código o nombre').fill('A-0001');
    await expect(page).toHaveURL(/q=A-0001/);
    await expect(rows).toHaveCount(1);
    await rows.getByTestId('file-link').click();
    await expect(page.getByRole('heading', { name: 'Colaborador demo 2', level: 1 })).toBeVisible();
    await expect(page.getByTestId('salaries').locator('tbody tr')).toHaveCount(1);
  });

  test('TC-PRL-003-06 Opened on screen', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const name = `Colaborador e2e ${Date.now()}`;
    const employeeId = await createEmployee(page, name);
    const code = freshEmployeeCode();
    let fileId: string | null = null;
    try {
      await page.goto('/nomina/expedientes');
      await page.getByTestId('open-file').click();
      const dialog = page.getByRole('dialog');
      await pick(page, dialog, 'Empleado', name);
      await dialog.getByLabel('Código de empleado').fill(code);
      await dialog.getByLabel('Puesto').fill('Agente e2e');
      await dialog.getByLabel('Fecha de ingreso').fill('01/06/2026');
      await pick(page, dialog, 'Sucursal', '0101');
      await dialog.getByLabel('Salario mensual').fill('4100.00');
      // T-PRL P1 (UC-PRL-003): the file says how the employee is paid; the default is the transfer, here a cheque is chosen.
      await expect(dialog.getByTestId('file-payment-method')).toContainText('Transferencia');
      await choose(page, dialog.getByTestId('file-payment-method'), 'Cheque');
      await dialog.getByTestId('save-file').click();

      await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
      fileId = /\/nomina\/expedientes\/([0-9a-f-]{36})/.exec(page.url())?.[1] ?? null;
      await expect(page.getByTestId('file-general')).toContainText(code);
      await expect(page.getByTestId('file-general')).toContainText('Forma de pago');
      await expect(page.getByTestId('file-general')).toContainText('Cheque');
      await expect(page.getByTestId('salaries').getByTestId('salary-amount')).toHaveText('4,100.00');
      await expect(page.getByTestId('file-status')).toHaveText('Activo');
    } finally {
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-003-09 TC-PRL-004-05 The advance frequency: offered to a fixed salary only, and a filter of the list (T-PRL P2)', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const name = `Colaborador e2e ${Date.now()}`;
    const employeeId = await createEmployee(page, name);
    const code = freshEmployeeCode();
    let fileId: string | null = null;
    try {
      await page.goto('/nomina/expedientes');
      await page.getByTestId('open-file').click();
      const dialog = page.getByRole('dialog');
      await pick(page, dialog, 'Empleado', name);
      await dialog.getByLabel('Código de empleado').fill(code);
      await dialog.getByLabel('Puesto').fill('Analista e2e');
      await dialog.getByLabel('Fecha de ingreso').fill('01/06/2026');
      await pick(page, dialog, 'Sucursal', '0101');
      await dialog.getByLabel('Salario mensual').fill('6000.00');
      // A guard's file (the form opens on "Turnos") is never offered the advance mode.
      await dialog.getByTestId('file-frequency').locator('mat-form-field').click();
      await expect(page.getByRole('option')).toHaveText(['La de la política de la empresa', 'Quincenal', 'Mensual']);
      await page.keyboard.press('Escape');
      // A fixed salary is: "Mensual con anticipo quincenal".
      await choose(page, dialog.getByTestId('file-scheme'), 'Salario fijo');
      await dialog.getByTestId('file-frequency').locator('mat-form-field').click();
      await expect(page.getByRole('option')).toHaveText([
        'La de la política de la empresa',
        'Quincenal',
        'Mensual',
        'Mensual con anticipo quincenal'
      ]);
      await page.getByRole('option', { name: 'Mensual con anticipo quincenal' }).click();
      await dialog.getByTestId('save-file').click();

      await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
      fileId = /\/nomina\/expedientes\/([0-9a-f-]{36})/.exec(page.url())?.[1] ?? null;
      await expect(page.getByTestId('file-general')).toContainText('Mensual con anticipo quincenal');

      // Back to a guard's scheme: the choice is let go, so the API is never sent the advance mode with turns.
      await page.getByTestId('edit-file').click();
      const edit = page.getByRole('dialog');
      await choose(page, edit.getByTestId('file-scheme'), 'Turnos (guardia)');
      await expect(edit.getByTestId('file-frequency')).not.toContainText('Mensual con anticipo quincenal');
      await edit.getByRole('button', { name: 'Cancelar' }).click();

      // The list's filter keeps the files of the frequency, in the URL: the demo's own (A-0002) and this one, no guard.
      await page.goto('/nomina/expedientes');
      await choose(page, page.getByTestId('frequency-filter'), 'Mensual con anticipo quincenal');
      await expect(page).toHaveURL(/frecuencia=MENSUAL_ANTICIPO/);
      const rows = page.getByTestId('labour-files').locator('tbody tr');
      await expect(rows.filter({ hasText: code })).toHaveCount(1);
      await expect(rows.filter({ hasText: 'A-0002' })).toHaveCount(1);
      await expect(rows.filter({ hasText: 'G-0001' })).toHaveCount(0);
      await expect(rows.filter({ hasText: 'A-0001' })).toHaveCount(0);
    } finally {
      await retire(browser, page, fileId, employeeId);
    }
  });

  // T-PRL P3: UC-PRL-007 is retired. A salary is proposed by human resources and approved by another person who types it back
  // (UC-PRL-051, UC-PRL-053, BR-PRL-042). The dates are the 1st or the 16th of a month before the termination `retire` writes (2026-12-01).
  test('TC-PRL-051-09 TC-PRL-053-10 A salary is proposed by human resources and approved, typed back, by the finance manager', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode());
      fileId = file.id;
      await page.goto(`/nomina/expedientes/${file.id}`);
      await page.getByTestId('change-salary').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('change-kind')).toContainText('Sueldo');
      await dialog.getByLabel('Sueldo mensual', { exact: true }).fill('4800.00');
      await dialog.getByLabel('Vigente desde').fill('16/11/2026');
      await dialog.getByLabel('Motivo').fill('Aumento por desempeño');
      await dialog.getByTestId('save-change').click();

      // The change waits, and the salary paid is still the previous one; human resources hold no approval.
      await expect(page).toHaveURL(/vista=cambios/);
      const pending = page.getByTestId('pending-change');
      await expect(pending).toContainText('4,800.00');
      await expect(pending).toContainText('16/11/2026');
      await expect(page.getByTestId('approve-change')).toHaveCount(0);
      await expect(page.getByTestId('change-salary').locator('button')).toBeDisabled();
      expect((await labourFile(page, file.id)).salaryInForce).toBe(450_000);

      // The finance manager approves: the salary typed back must be the proposed one.
      await finance.goto(`/nomina/expedientes/${file.id}?vista=cambios`);
      await finance.getByTestId('approve-change').click();
      const approve = finance.getByRole('dialog');
      await approve.getByLabel('Sueldo mensual propuesto').fill('4700.00');
      await approve.getByTestId('confirm-approve').click();
      await expect(approve.getByTestId('approve-error')).toContainText('no coincide');
      await approve.getByLabel('Sueldo mensual propuesto').fill('4800.00');
      await approve.getByTestId('confirm-approve').click();
      await expect(finance.getByRole('dialog')).toHaveCount(0);

      await expect(finance.getByTestId('pending-change')).toHaveCount(0);
      const decided = finance.getByTestId('changes').locator('tr[data-kind="SUELDO"]');
      await expect(decided).toHaveAttribute('data-status', 'APROBADO');
      await expect(decided.getByTestId('change-value')).toHaveText('4,800.00');
      expect((await labourFile(page, file.id)).salaryInForce).toBe(480_000);
      // The salary history of the file's data shows it, newest first.
      await page.goto(`/nomina/expedientes/${file.id}`);
      const rows = page.getByTestId('salaries').locator('tbody tr');
      await expect(rows).toHaveCount(2);
      await expect(rows.first()).toContainText('16/11/2026');
      await expect(rows.first().getByTestId('salary-amount')).toHaveText('4,800.00');
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-054-04 The finance manager rejects a pending change from "Autorizaciones" with a reason, and human resources propose again', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const code = freshEmployeeCode();
      const file = await openFile(page, employeeId, code);
      fileId = file.id;
      await proposeChange(page, file.id, {
        kind: 'COMISION',
        amount: 150_000,
        effectiveFrom: '2026-11-01',
        support: 'Convenio de comisión'
      });

      await finance.goto('/nomina/autorizaciones');
      const row = finance.getByTestId('tray-changes').locator(`tr[data-code="${code}"]`);
      await expect(row).toContainText('Comisión');
      await expect(row).toContainText('1,500.00');
      await row.getByTestId('reject-change').click();
      await confirmDialog(finance, 'Rechazar', 'El monto no coincide con el convenio');
      await expect(row).toHaveCount(0);

      await finance.goto(`/nomina/expedientes/${file.id}?vista=cambios`);
      const decided = finance.getByTestId('changes').locator('tr[data-kind="COMISION"]');
      await expect(decided).toHaveAttribute('data-status', 'RECHAZADO');
      await expect(decided.getByTestId('change-detail')).toContainText('El monto no coincide con el convenio');
      await expect(finance.getByTestId('concept-row')).toHaveCount(0);

      // Nothing is pending: human resources may propose another change straight away.
      await page.goto(`/nomina/expedientes/${file.id}?vista=cambios`);
      await expect(page.getByTestId('propose-change').locator('button')).toBeEnabled();
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-053-03 The proposer cannot approve a change, an administrator included: the buttons say why', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode());
      fileId = file.id;
      const change = await proposeChange(page, file.id, { kind: 'BONO_EXTRA', amount: 100_000, effectiveFrom: '2026-11-01' });
      await page.goto(`/nomina/expedientes/${file.id}?vista=cambios`);
      await expect(page.getByTestId('approve-change').locator('button')).toBeDisabled();
      await expect(page.getByTestId('reject-change').locator('button')).toBeDisabled();
      await expect(page.getByTestId('own-change')).toContainText('Usted propuso este cambio');
      // The server decides: the API refuses the proposer too.
      const answer = await page.request.post(`/api/v1/payroll/pay-changes/${change.id}/approve`, {
        headers: await headers(page, { 'If-Match': `"${change.version}"` })
      });
      expect(answer.status()).toBe(422);
      expect(((await answer.json()) as { code: string }).code).toBe('APR_SEGREGATION_OF_DUTIES');
    } finally {
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-056-06 TC-PRL-058-06 TC-PRL-059-05 A staff document is recorded by human resources and decided by the finance manager', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    let fileId: string | null = null;
    try {
      const code = freshEmployeeCode();
      const file = await openFile(page, employeeId, code);
      fileId = file.id;
      await page.goto(`/nomina/expedientes/${file.id}?vista=documentos`);
      await page.getByTestId('record-document').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('document-kind')).toContainText('Ausencia sin goce');
      await dialog.getByLabel('Desde').fill('07/12/2026');
      await dialog.getByLabel('Hasta').fill('08/12/2026');
      await expect(dialog.getByTestId('document-days')).toContainText('2');
      await dialog.getByLabel('Referencia').fill('Acta e2e 12-2026');
      await dialog.getByTestId('save-document').click();
      const row = page.getByTestId('document-row').filter({ hasText: 'Acta e2e 12-2026' });
      await expect(row).toHaveAttribute('data-status', 'PENDIENTE');
      await expect(page.getByTestId('pending-banner')).toBeVisible();
      // Human resources record it; they hold no approval.
      await expect(page.getByTestId('approve-document')).toHaveCount(0);

      // The finance manager finds it in "Autorizaciones" and approves it.
      await finance.goto('/nomina/autorizaciones');
      const tray = finance.getByTestId('tray-documents').locator(`tr[data-code="${code}"]`);
      await expect(tray).toContainText('Ausencia sin goce');
      await tray.getByTestId('approve-document').click();
      await confirmDialog(finance, 'Aprobar');
      await expect(tray).toHaveCount(0);
      await finance.goto(`/nomina/expedientes/${file.id}?vista=documentos`);
      await expect(finance.getByTestId('document-row').filter({ hasText: 'Acta e2e 12-2026' })).toHaveAttribute('data-status', 'APROBADO');

      // A second one is rejected with a reason; the administrator who recorded a third cannot decide it.
      await recordDocument(page, file.id, {
        kind: 'SUSPENSION',
        dateFrom: '2026-12-10',
        dateTo: '2026-12-10',
        reference: 'Acta e2e 13-2026'
      });
      await recordDocument(admin, file.id, {
        kind: 'PERMISO_CON_GOCE',
        dateFrom: '2026-12-11',
        dateTo: '2026-12-11',
        reference: 'Permiso e2e'
      });
      await finance.reload();
      const suspension = finance.getByTestId('document-row').filter({ hasText: 'Acta e2e 13-2026' });
      await suspension.getByTestId('reject-document').click();
      await confirmDialog(finance, 'Rechazar', 'El acta no corresponde al empleado');
      await expect(suspension).toHaveAttribute('data-status', 'RECHAZADO');
      await expect(suspension.getByTestId('document-detail')).toContainText('El acta no corresponde al empleado');
      await admin.goto(`/nomina/expedientes/${file.id}?vista=documentos`);
      const leave = admin.getByTestId('document-row').filter({ hasText: 'Permiso e2e' });
      await expect(leave.getByTestId('approve-document').locator('button')).toBeDisabled();
      await expect(leave.getByTestId('own-document')).toContainText('Usted registró este documento');
    } finally {
      await admin.context().close();
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-055-04 A loan is proposed within its bounds, approved, and the tab "Préstamos" shows it', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode());
      fileId = file.id;
      await page.goto(`/nomina/expedientes/${file.id}?vista=cambios`);
      await page.getByTestId('propose-change').click();
      const dialog = page.getByRole('dialog');
      await choose(page, dialog.getByTestId('change-kind'), 'Préstamo');
      await dialog.getByLabel('Capital del préstamo').fill('12000.00');
      // The instalment goes from the principal over 24 months to the principal over 5 (BR-PRL-046).
      await expect(dialog.getByTestId('loan-bounds')).toContainText('500.00');
      await expect(dialog.getByTestId('loan-bounds')).toContainText('2,400.00');
      await dialog.getByLabel('Cuota mensual').fill('100.00');
      await dialog.getByLabel('Vigente desde').fill('01/11/2026');
      await dialog.getByLabel('Autorización escrita').fill('AUT-E2E-0001');
      await dialog.getByTestId('save-change').click();
      await expect(dialog.getByTestId('change-error')).toContainText('La cuota mensual debe estar entre');
      await dialog.getByLabel('Cuota mensual').fill('1000.00');
      await dialog.getByTestId('save-change').click();
      await expect(page.getByTestId('pending-change')).toContainText('12,000.00');

      const change = (await changesOf(page, file.id))[0];
      await approveChange(finance, change);
      await page.goto(`/nomina/expedientes/${file.id}?vista=prestamos`);
      const loan = page.getByTestId('loan-row');
      await expect(loan).toHaveCount(1);
      await expect(loan.getByTestId('loan-principal')).toHaveText('12,000.00');
      await expect(loan.getByTestId('loan-instalment')).toHaveText('1,000.00');
      await expect(loan.getByTestId('loan-balance')).toHaveText('12,000.00');
      await expect(loan).toContainText('Activo');
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-009-04 Terminated on screen', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode());
      fileId = file.id;
      await page.goto(`/nomina/expedientes/${file.id}`);
      await page.getByTestId('terminate').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Fecha de baja').fill('30/11/2026');
      await dialog.getByLabel('Motivo').fill('Renuncia voluntaria');
      await dialog.getByRole('button', { name: 'Confirmar' }).click();

      await expect(page.getByTestId('file-status')).toHaveText('Baja');
      await expect(page.getByTestId('terminated')).toContainText('30/11/2026');
      await expect(page.getByTestId('file-actions')).toHaveCount(0);
      expect((await labourFile(page, file.id)).status).toBe('BAJA');
    } finally {
      await retire(browser, page, fileId, employeeId);
    }
  });
});
