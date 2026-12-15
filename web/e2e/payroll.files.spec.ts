import { expect, test } from '@playwright/test';
import { choose } from './support/inventory';
import { openMenuEntry } from './support/menu';
import { createEmployee, freshEmployeeCode, labourFile, openFile, retire } from './support/payroll';
import { pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';

// The first company's two demo labour files (db/seeds/170_demo_payroll.sql, invented people): "G-0001", a guard of "Colaborador
// demo 1" at Q4,002.28, and "A-0001", an assistant of "Colaborador demo 2" at Q5,500.00. A file and its salaries are never deleted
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

  test('TC-PRL-007-05 A new salary on screen', async ({ page, browser }) => {
    await signIn(page, USERS.hr);
    const employeeId = await createEmployee(page, `Colaborador e2e ${Date.now()}`);
    let fileId: string | null = null;
    try {
      const file = await openFile(page, employeeId, freshEmployeeCode());
      fileId = file.id;
      await page.goto(`/nomina/expedientes/${file.id}`);
      await page.getByTestId('new-salary').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Vigente desde').fill('01/11/2026');
      await dialog.getByLabel('Salario mensual').fill('4800.00');
      await dialog.getByLabel('Motivo').fill('Aumento por desempeño');
      await dialog.getByTestId('save-salary').click();

      const rows = page.getByTestId('salaries').locator('tbody tr');
      await expect(rows).toHaveCount(2);
      // Newest first.
      await expect(rows.first()).toContainText('01/11/2026');
      await expect(rows.first().getByTestId('salary-amount')).toHaveText('4,800.00');
      await expect(rows.first()).toContainText('Aumento por desempeño');
    } finally {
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
