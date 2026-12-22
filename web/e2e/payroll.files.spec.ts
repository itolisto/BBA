import { expect, test } from '@playwright/test';
import { headers } from './support/api';
import { choose } from './support/inventory';
import { openMenuEntry } from './support/menu';
import {
  applicationsOf,
  approveChange,
  approveOpening,
  changesOf,
  createEmployee,
  freshEmployeeCode,
  labourFile,
  openFile,
  openingsOf,
  proposeChange,
  recordDocument,
  recordOpening,
  requestApplication,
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
      // PAY-12: the employee box is focused as the dialog opens, and its list stays closed until the person types.
      await expect(dialog.getByRole('combobox', { name: 'Empleado' })).toBeFocused();
      await expect(page.getByRole('listbox')).toHaveCount(0);
      await pick(page, dialog, 'Empleado', name);
      await dialog.getByLabel('Código de empleado').fill(code);
      await dialog.getByLabel('Puesto').fill('Agente e2e');
      await dialog.getByLabel('Fecha de ingreso').fill('01/06/2026');
      await pick(page, dialog, 'Sucursal', '0101');
      // V338 HR-1: no spec ends a file any more, so what a spec leaves open carries the pair a later run needs (BR-PRL-041).
      await pick(page, dialog, 'Línea de negocio', 'Corporativo');
      await pick(page, dialog, 'Centro de costo', 'Administración');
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
      // V338 HR-1: no spec ends a file any more, so what a spec leaves open carries the pair a later run needs (BR-PRL-041).
      await pick(page, dialog, 'Línea de negocio', 'Corporativo');
      await pick(page, dialog, 'Centro de costo', 'Administración');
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

      // Back to a guard's scheme (V338 HR-3: "Editar" asks for a change in the scope "Contrato"; the API refuses the advance mode with turns
      // and the request is not saved, BR-PRL-021).
      await page.getByTestId('edit-file').click();
      const edit = page.getByRole('dialog');
      await edit.getByTestId('file-scopes').locator('[data-value="CONTRATO"]').click();
      await choose(page, edit.getByTestId('fc-scheme'), 'Turnos (guardia)');
      await edit.getByTestId('fc-support').locator('textarea').fill('Pasa a turnos de guardia');
      await edit.getByTestId('fc-send').click();
      await expect(edit.getByTestId('fc-error')).toBeVisible();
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
      await dialog.getByTestId('change-amount').locator('input').fill('4800.00');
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

      // The change is decided from the file's tab (the board of Autorizaciones holds the same decision, one path each).
      await finance.goto(`/nomina/expedientes/${file.id}?vista=cambios`);
      const pending = finance.getByTestId('pending-change');
      await expect(pending).toContainText('Comisión');
      await expect(pending).toContainText('1,500.00');
      await finance.getByTestId('reject-change').click();
      await confirmDialog(finance, 'Cerrar sin autorizar', 'El monto no coincide con el convenio');
      await expect(pending).toHaveCount(0);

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

      // The finance manager approves it from the file's tab "Documentos".
      await finance.goto(`/nomina/expedientes/${file.id}?vista=documentos`);
      const tray = finance.getByTestId('document-row').filter({ hasText: 'Acta e2e 12-2026' });
      await expect(tray).toContainText('Ausencia sin goce');
      await tray.getByTestId('approve-document').click();
      await confirmDialog(finance, 'Aprobar');
      await expect(finance.getByTestId('document-row').filter({ hasText: 'Acta e2e 12-2026' })).toHaveAttribute('data-status', 'APROBADO');

      // A second one is returned with a note (V338 HR-3: "Devolver"; a suspension is no longer recorded as a document, BR-PRL-047); the
      // administrator who recorded a third cannot decide it.
      await recordDocument(page, file.id, {
        kind: 'AUSENCIA_SIN_GOCE',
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
      await confirmDialog(finance, 'Devolver', 'El acta no corresponde al empleado');
      await expect(suspension).toHaveAttribute('data-status', 'DEVUELTA');
      await expect(suspension.getByTestId('document-detail')).toContainText('El acta no corresponde al empleado');
      // The recorder corrects the returned document and sends it again (UC-PRL-123): pending, on the same row of the file.
      await page.reload();
      const returned = page.getByTestId('document-row').filter({ hasText: 'Acta e2e 13-2026' });
      await expect(returned).toHaveAttribute('data-status', 'DEVUELTA');
      await expect(returned.getByTestId('approve-document')).toHaveCount(0);
      await returned.getByTestId('correct-document').click();
      const correction = page.getByRole('dialog');
      await expect(correction.getByTestId('returned-note')).toContainText('El acta no corresponde al empleado');
      await correction.getByLabel('Referencia').fill('Acta e2e 13-2026 corregida');
      await correction.getByTestId('save-document').click();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(page.getByTestId('document-row').filter({ hasText: 'Acta e2e 13-2026 corregida' })).toHaveAttribute(
        'data-status',
        'PENDIENTE'
      );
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

  test('TC-PRL-061-07 An opening is recorded on the tab "Prestaciones" and another person approves it (TC-PRL-062-05)', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      // Hired before the aguinaldo's cycle that starts on 1 December 2026, so the cycle is open to a balance.
      const file = await openFile(page, employeeId, freshEmployeeCode(), '2025-06-01', 'MENSUAL', 450000, '2026-01-01');
      fileId = file.id;
      await page.goto(`/nomina/expedientes/${file.id}?vista=prestaciones`);
      await page.getByTestId('record-opening').click();
      const dialog = page.getByRole('dialog');
      await choose(page, dialog.getByTestId('opening-benefit'), 'Aguinaldo');
      await dialog.getByTestId('opening-amount').locator('input').fill('5000.00');
      await dialog.getByTestId('opening-reference').locator('input').fill('Saldo inicial e2e');
      await dialog.getByTestId('save-opening').click();
      await expect(dialog).toHaveCount(0);

      // Pending: the account does not move until another person approves it.
      const row = page.getByTestId('opening-row').filter({ hasText: 'Aguinaldo' });
      await expect(row).toHaveAttribute('data-status', 'PENDIENTE');
      await expect(page.getByTestId('benefits-pending')).toBeVisible();

      await finance.goto(`/nomina/autorizaciones`);
      const tray = finance.getByTestId('tray-openings').getByTestId('opening-row').filter({ hasText: file.employeeCode });
      await expect(tray).toHaveCount(1);
      await tray.getByTestId('approve-opening').click();
      await confirmDialog(finance, 'Aprobar');
      await expect(tray).toHaveCount(0);

      await page.reload();
      await expect(page.getByTestId('opening-row').filter({ hasText: 'Aguinaldo' })).toHaveAttribute('data-status', 'APROBADO');
      const account = page.locator('[data-testid="account-row"][data-benefit="AGUINALDO"]');
      await expect(account.getByTestId('account-balance')).toHaveText('5,000.00');
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-060-07 The tab "Prestaciones" shows the four accounts, the openings and the applications', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode(), '2025-06-01', 'MENSUAL', 450000, '2026-01-01');
      fileId = file.id;
      // An opening for each of the four benefits gives it an account (the vacation's holds days, the severance's cycle starts on the hire date).
      const openings = [
        { benefit: 'AGUINALDO', cycleStart: '2026-12-01', amount: 500000 },
        { benefit: 'BONO14', cycleStart: '2026-07-01', amount: 200000 },
        { benefit: 'VACACION', cycleStart: '2026-06-01', amount: 0, days: 10000 },
        { benefit: 'INDEMNIZACION', cycleStart: '2025-06-01', amount: 300000 }
      ];
      for (const opening of openings) await approveOpening(finance, await recordOpening(page, file.id, opening));
      await requestApplication(page, file.id, { benefit: 'AGUINALDO', amount: 100000, date: '2026-12-01' });

      await page.goto(`/nomina/expedientes/${file.id}`);
      await page.getByRole('tab', { name: /^Prestaciones/ }).click();
      await expect(page).toHaveURL(/vista=prestaciones/);
      // The four benefits have an account, the opening and the application are listed under theirs.
      for (const benefit of ['AGUINALDO', 'BONO14', 'VACACION', 'INDEMNIZACION'])
        await expect(page.locator(`[data-testid="account-row"][data-benefit="${benefit}"]`).first()).toBeVisible();
      await expect(page.getByTestId('opening-row')).toHaveCount(4);
      const opening = page.getByTestId('opening-row').filter({ hasText: 'Aguinaldo' });
      await expect(opening).toHaveAttribute('data-status', 'APROBADO');
      await expect(opening).toContainText('5,000.00');
      const application = page.getByTestId('application-row').filter({ hasText: 'Aguinaldo' });
      await expect(application).toHaveAttribute('data-status', 'PENDIENTE');
      await expect(application.getByTestId('application-amount')).toHaveText('1,000.00');
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-063-04 A pending opening is rejected with a reason', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode(), '2025-06-01', 'MENSUAL', 450000, '2026-01-01');
      fileId = file.id;
      await recordOpening(page, file.id, { benefit: 'BONO14', cycleStart: '2026-07-01', amount: 120000 });

      await finance.goto(`/nomina/expedientes/${file.id}?vista=prestaciones`);
      const row = finance.getByTestId('opening-row').filter({ hasText: 'Bono 14' });
      await expect(row).toHaveAttribute('data-status', 'PENDIENTE');
      await row.getByTestId('reject-opening').click();
      await confirmDialog(finance, 'Rechazar', 'Saldo sin soporte e2e');
      await expect(row).toHaveAttribute('data-status', 'RECHAZADO');
      await expect(row.getByTestId('opening-reason')).toContainText('Saldo sin soporte e2e');
      const stored = (await openingsOf(finance, file.id))[0];
      expect(stored.status).toBe('RECHAZADO');
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-070-04 A pending application is rejected with a reason', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode(), '2025-06-01', 'MENSUAL', 450000, '2026-01-01');
      fileId = file.id;
      await approveOpening(finance, await recordOpening(page, file.id, { benefit: 'AGUINALDO', cycleStart: '2026-12-01', amount: 500000 }));
      await requestApplication(page, file.id, { benefit: 'AGUINALDO', amount: 100000, date: '2026-12-01' });

      await finance.goto(`/nomina/expedientes/${file.id}?vista=prestaciones`);
      const row = finance.getByTestId('application-row').filter({ hasText: 'Aguinaldo' });
      await expect(row).toHaveAttribute('data-status', 'PENDIENTE');
      await row.getByTestId('reject-application').click();
      await confirmDialog(finance, 'Rechazar', 'Sin solicitud escrita e2e');
      await expect(row).toHaveAttribute('data-status', 'RECHAZADA');
      await expect(row.getByTestId('application-detail')).toHaveText('Sin solicitud escrita e2e');
      expect((await applicationsOf(finance, file.id))[0].status).toBe('RECHAZADA');
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-073-04 A pending opening waits in the queue "Autorizaciones" for the finance manager', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode(), '2025-06-01', 'MENSUAL', 450000, '2026-01-01');
      fileId = file.id;
      await recordOpening(page, file.id, { benefit: 'AGUINALDO', cycleStart: '2026-12-01', amount: 500000 });

      await finance.goto('/');
      await openMenuEntry(finance, 'payroll-approvals');
      await expect(finance.getByRole('heading', { name: 'Autorizaciones', level: 1 })).toBeVisible();
      const tray = finance.getByTestId('tray-openings');
      const row = tray.getByTestId('opening-row').filter({ hasText: file.employeeCode });
      await expect(row).toHaveCount(1);
      await expect(row).toContainText('Aguinaldo');
      await expect(row).toContainText('5,000.00');
      await expect(row.getByTestId('approve-opening')).toBeEnabled();
      await expect(row.getByTestId('reject-opening')).toBeEnabled();
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-067-08 An application is requested, approved, paid by treasury and voided (TC-PRL-069-06, TC-PRL-071-11, TC-PRL-072-07)', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    const treasury = await personPage(browser, USERS.treasury);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode(), '2025-06-01', 'MENSUAL', 450000, '2026-01-01');
      fileId = file.id;
      await approveOpening(finance, await recordOpening(page, file.id, { benefit: 'AGUINALDO', cycleStart: '2026-12-01', amount: 500000 }));

      await page.goto(`/nomina/expedientes/${file.id}?vista=prestaciones`);
      await page.getByTestId('request-application').click();
      const dialog = page.getByRole('dialog');
      await choose(page, dialog.getByTestId('application-benefit'), 'Aguinaldo');
      await expect(dialog.getByTestId('application-available')).toContainText('5,000.00');
      // Above the available balance, the dialog refuses with the figures.
      await dialog.getByTestId('application-amount').locator('input').fill('6000.00');
      await dialog.getByTestId('application-reference').locator('input').fill('Solicitud e2e');
      await dialog.getByTestId('save-application').click();
      await expect(dialog.getByTestId('application-error')).toContainText('5,000.00');
      await dialog.getByTestId('application-amount').locator('input').fill('1000.00');
      await dialog.getByTestId('save-application').click();
      await expect(dialog).toHaveCount(0);

      const row = page.getByTestId('application-row').filter({ hasText: 'Aguinaldo' });
      await expect(row).toHaveAttribute('data-status', 'PENDIENTE');
      // Human resources holds no `payroll_change.approve`: the row offers it no step to decide (the server would refuse it as well).
      await expect(row.getByTestId('approve-application')).toHaveCount(0);
      await expect(row.getByTestId('reject-application')).toHaveCount(0);

      await finance.goto('/nomina/autorizaciones');
      const tray = finance.getByTestId('tray-applications').getByTestId('application-row').filter({ hasText: file.employeeCode });
      await tray.getByTestId('approve-application').click();
      await confirmDialog(finance, 'Aprobar');
      await expect(tray).toHaveCount(0);

      // Treasury pays it from "Lotes de nómina" (by cheque, a number only); the approver cannot pay it.
      await treasury.goto('/nomina/lotes');
      const queued = treasury.getByTestId('queue-row').filter({ hasText: file.employeeCode });
      await expect(queued.getByTestId('queue-amount')).toHaveText('1,000.00');
      await queued.getByTestId('pay-application').click();
      const pay = treasury.getByRole('dialog');
      // An account's option reads its name and number, so it is matched by the name.
      await pay.getByTestId('pay-application-bank').locator('mat-form-field').click();
      await treasury.getByRole('option', { name: /BAC Monetaria quetzales/ }).click();
      await expect(treasury.getByRole('listbox')).toHaveCount(0);
      await choose(treasury, pay.getByTestId('pay-application-method'), 'Cheque');
      await pay.getByTestId('pay-application-reference').locator('input').fill(String(Date.now()));
      await pay.getByTestId('save-pay-application').click();
      await expect(pay).toHaveCount(0);
      await expect(queued).toHaveCount(0);

      const paid = (await applicationsOf(page, file.id))[0];
      expect(paid.status).toBe('PAGADA');

      // The finance manager voids the payment (not the payer); the account has the amount again.
      await finance.goto(`/nomina/expedientes/${file.id}?vista=prestaciones`);
      const paidRow = finance.getByTestId('application-row').filter({ hasText: 'Aguinaldo' });
      await paidRow.getByTestId('void-application').click();
      await confirmDialog(finance, 'Anular pago', 'Prueba e2e');
      await expect(paidRow).toHaveAttribute('data-status', 'ANULADA');
      expect((await applicationsOf(page, file.id))[0].status).toBe('ANULADA');
    } finally {
      await treasury.context().close();
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('UC-PRL-067 (T-PRL D-2) Severance may be asked for at any time, capped at the balance, with its three notes', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    const finance = await personPage(browser, USERS.finance);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode(), '2025-06-01', 'MENSUAL', 450000, '2026-01-01');
      fileId = file.id;
      await approveOpening(
        finance,
        await recordOpening(page, file.id, { benefit: 'INDEMNIZACION', cycleStart: '2025-06-01', amount: 300000 })
      );
      await page.goto(`/nomina/expedientes/${file.id}?vista=prestaciones`);
      await page.getByTestId('request-application').click();
      const dialog = page.getByRole('dialog');
      await choose(page, dialog.getByTestId('application-benefit'), 'Indemnización');
      const notes = dialog.getByTestId('severance-notes');
      await expect(notes).toContainText('hasta el saldo devengado');
      await expect(notes).toContainText('finiquito');
      await expect(notes).toContainText('provisional');
      await expect(dialog.getByTestId('application-available')).toContainText('3,000.00');
      await dialog.getByTestId('application-amount').locator('input').fill('800.00');
      await dialog.getByTestId('application-reference').locator('input').fill('Anticipo de indemnización e2e');
      await dialog.getByTestId('save-application').click();
      await expect(dialog).toHaveCount(0);
      expect((await applicationsOf(page, file.id)).map((item) => item.benefit)).toEqual(['INDEMNIZACION']);
      expect((await openingsOf(page, file.id)).length).toBe(1);
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  test('TC-PRL-112-01 TC-PRL-117-01 "Editar" proposes a request per scope and another person approves it; the file then shows the data (UC-PRL-006 retired in the web)', async ({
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
      await page.goto(`/nomina/expedientes/${file.id}`);
      await expect(page.getByTestId('file-personal')).toContainText('Dirección');
      await expect(page.getByTestId('file-changes')).toHaveCount(0);

      // The first tab, "Identidad": the address and the phone, with the reason. The file does not change until another person approves.
      await page.getByTestId('edit-file').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('fc-address').locator('input').fill('6a. avenida 12-34, zona 1');
      await dialog.getByTestId('fc-phone').locator('input').fill('5555-1234');
      await dialog.getByTestId('fc-support').locator('textarea').fill('Datos entregados por el empleado');
      await dialog.getByTestId('fc-send').click();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      const identity = page.getByTestId('file-change-row').filter({ hasText: 'Identidad' });
      await expect(identity).toHaveAttribute('data-status', 'PENDIENTE');
      await expect(page.getByTestId('file-change-open')).toContainText('1');
      await expect(page.getByTestId('file-personal')).not.toContainText('6a. avenida 12-34, zona 1');

      // "Libro de salarios" needs no reason; one open request per scope, so a second "Identidad" is refused by the API with its code.
      await page.getByTestId('edit-file').click();
      const book = page.getByRole('dialog');
      await book.getByTestId('file-scopes').locator('[data-value="LIBRO"]').click();
      await book.getByTestId('fc-nationality').locator('input').fill('Guatemalteca');
      await book.getByTestId('fc-send').click();
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(page.getByTestId('file-change-row').filter({ hasText: 'Libro de salarios' })).toHaveAttribute(
        'data-status',
        'PENDIENTE'
      );
      await page.getByTestId('edit-file').click();
      const again = page.getByRole('dialog');
      await again.getByTestId('fc-phone').locator('input').fill('5555-9999');
      await again.getByTestId('fc-support').locator('textarea').fill('Otro motivo');
      await again.getByTestId('fc-send').click();
      await expect(again.getByTestId('fc-error')).toContainText('solicitud abierta');
      await again.getByRole('button', { name: 'Cancelar' }).click();

      // The finance manager approves both from "Cambios de sueldo y prestaciones"; the proposer's own row says why it cannot.
      await finance.goto('/nomina/cambios');
      for (const label of ['Identidad', 'Libro de salarios']) {
        const row = finance.locator(`tr[data-code="${code}"][data-type="FILE"]`).filter({ hasText: label });
        await row.getByTestId('request-approve').click();
        await finance.getByTestId('confirm-comment').click();
        await expect(finance.getByRole('dialog')).toHaveCount(0);
        await expect(row).toHaveAttribute('data-status', 'AUTORIZADA');
      }
      await page.goto(`/nomina/expedientes/${file.id}`);
      const personal = page.getByTestId('file-personal');
      await expect(personal).toContainText('6a. avenida 12-34, zona 1');
      await expect(personal).toContainText('5555-1234');
      await expect(personal).toContainText('Guatemalteca');
      await expect(page.getByTestId('file-change-row').filter({ hasText: 'Identidad' })).toHaveAttribute('data-status', 'AUTORIZADA');
      // The request's history: its number, its revision and its values.
      await page.getByTestId('file-change-row').filter({ hasText: 'Identidad' }).getByTestId('file-change-open-detail').click();
      const detail = page.getByRole('dialog');
      await expect(detail.getByTestId('fc-summary')).toContainText('FI-');
      await expect(detail.getByTestId('fc-values')).toContainText('5555-1234');
      await expect(detail.getByTestId('fc-revision')).toHaveCount(1);
      await detail.getByTestId('fc-close').click();
    } finally {
      await finance.context().close();
      await retire(browser, page, fileId, employeeId);
    }
  });

  // UC-PRL-009 is retired (V338 HR-1): a file ends with a Baja authorised by a run's approval. Stage 5 covers the Baja on screen in
  // payroll.movements.spec.ts; here the file's page offers no "Dar de baja" button any more.
  test('TC-PRL-009-04 The file page has no termination button', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode());
      fileId = file.id;
      await page.goto(`/nomina/expedientes/${file.id}`);
      await expect(page.getByTestId('file-status')).toHaveText('Activo');
      await expect(page.getByTestId('terminate')).toHaveCount(0);
      await expect(page.getByRole('button', { name: 'Dar de baja' })).toHaveCount(0);
    } finally {
      await retire(browser, page, fileId, employeeId);
    }
  });
});
