import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// The first company's three demo employees (db/seeds/160_demo_employees.sql, invented people): "Colaborador demo 1" with its bank
// details verified, "Colaborador demo 2" with its details set by the accountant and waiting for verification, "Colaborador demo 3"
// inactive with none. Employees are never deleted (BR-SUP-023): a spec that registers one deactivates it in `finally`, and one that
// verifies the second's details sets them again as the accountant, which clears the verification as before.

interface EmployeeJson {
  id: string;
  name: string;
  version: number;
  bankAccountNumber: string | null;
  bankVerified: boolean;
}

async function employeeByName(page: Page, name: string): Promise<EmployeeJson> {
  const answer = await page.request.get(`/api/v1/employees?q=${encodeURIComponent(name)}`);
  const items = ((await answer.json()) as { items: EmployeeJson[] }).items;
  const employee = items.find((item) => item.name === name);
  if (!employee) throw new Error(`no employee ${name}`);
  return employee;
}

async function employee(page: Page, id: string): Promise<EmployeeJson> {
  return (await (await page.request.get(`/api/v1/employees/${id}`)).json()) as EmployeeJson;
}

/** A CUI no other employee of the company has: 13 digits, the first not zero. */
const freshCui = (): string => String(2_000_000_000_000 + Math.floor(Math.random() * 7_000_000_000_000));

test.describe('UC-SUP-010..015 The employee record', () => {
  test('TC-SUP-010-05 The list on screen', async ({ page }) => {
    await signIn(page, USERS.contador);
    await openMenuEntry(page, 'employees');
    await expect(page.getByRole('heading', { name: 'Empleados', level: 1 })).toBeVisible();
    const rows = page.getByTestId('employees').locator('tbody tr');
    const first = rows.filter({ hasText: 'Colaborador demo 1' });
    await expect(first.getByTestId('employee-verification')).toHaveText('Verificada');
    await expect(rows.filter({ hasText: 'Colaborador demo 2' }).getByTestId('employee-verification')).toHaveText('Por verificar');
    await expect(rows.filter({ hasText: 'Colaborador demo 3' }).getByTestId('employee-status')).toHaveText('Inactivo');

    // By the seeded CUI: a search with digits also reads the CUI and the NIT, and registered employees' CUIs are random.
    await page.getByLabel('Buscar por código, nombre, CUI o NIT').fill('1000000000202');
    await expect(page).toHaveURL(/q=1000000000202/);
    await expect(rows).toHaveCount(1);
    await expect(rows).toContainText('Colaborador demo 2');
    await rows.getByTestId('employee-link').click();
    await expect(page.getByRole('heading', { name: 'Colaborador demo 2', level: 1 })).toBeVisible();
  });

  test('TC-SUP-012-04 Registered on screen', async ({ page }) => {
    await signIn(page, USERS.contador);
    await page.goto('/socios/empleados');
    const name = `Colaborador e2e ${Date.now()}`;
    let id: string | null = null;
    try {
      await page.getByTestId('new-employee').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Nombre').fill(name);
      await dialog.getByLabel('CUI').fill(freshCui());
      // PARTNERS-08: the bank is picked from the list, as the suppliers' is.
      await dialog.getByRole('combobox', { name: 'Banco', exact: true }).click();
      await page.getByRole('option', { name: 'Banrural', exact: true }).click();
      await dialog.getByRole('combobox', { name: 'Tipo de cuenta' }).click();
      await page.getByRole('option', { name: 'Ahorro', exact: true }).click();
      await dialog.getByLabel('Número de cuenta').fill('0009000909');
      await dialog.getByTestId('save-employee').click();

      await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
      id = /\/socios\/empleados\/([0-9a-f-]{36})/.exec(page.url())?.[1] ?? null;
      await expect(page.locator('bba-page-header')).toContainText(/EMP-\d{4}-\d{6}/);
      await expect(page.getByTestId('employee-verification')).toHaveText('Por verificar');
      // The accountant set the details and holds no `employee.verify`: no verification on its page (BR-SUP-023).
      await expect(page.getByTestId('verify-bank')).toHaveCount(0);
    } finally {
      if (id) {
        // Never deleted: deactivated, as the finance manager (`employee.block`).
        const finance = await personPage(page.context().browser()!, USERS.finance);
        try {
          const stored = await employee(finance, id);
          await finance.request.post(`/api/v1/employees/${id}/status`, {
            headers: await headers(finance, { 'If-Match': `"${stored.version}"` }),
            data: { status: 'INACTIVO', reason: 'Prueba e2e' }
          });
        } finally {
          await finance.context().close();
        }
      }
    }
  });

  test('TC-SUP-014-05 Verified on screen by another person', async ({ page, browser }) => {
    const accountant = await personPage(browser, USERS.contador);
    const before = await employeeByName(accountant, 'Colaborador demo 2');
    expect(before.bankVerified).toBe(false);
    try {
      // The accountant's own page offers no verification.
      await accountant.goto(`/socios/empleados/${before.id}`);
      await expect(accountant.getByRole('heading', { name: 'Colaborador demo 2', level: 1 })).toBeVisible();
      await expect(accountant.getByTestId('verify-bank')).toHaveCount(0);

      await signIn(page, USERS.finance);
      await page.goto(`/socios/empleados/${before.id}`);
      await expect(page.getByTestId('employee-verification')).toHaveText('Por verificar');
      await page.getByTestId('verify-bank').click();
      await page.getByRole('dialog').getByRole('button', { name: 'Verificar' }).click();
      await expect(page.getByTestId('employee-verification')).toHaveText('Verificada');
      await expect(page.getByTestId('bank')).toContainText('(por usted)');
      await expect(page.getByTestId('verify-bank')).toHaveCount(0);
    } finally {
      // Back to waiting: the accountant changes the account and sets it back, which clears the verification and leaves them its
      // setter (UC-SUP-013 A2).
      const stored = await employee(accountant, before.id);
      if (stored.bankVerified) {
        const changed = await accountant.request.patch(`/api/v1/employees/${before.id}`, {
          headers: await headers(accountant, { 'If-Match': `"${stored.version}"` }),
          data: { bankAccountNumber: `${before.bankAccountNumber}9` }
        });
        const middle = (await changed.json()) as EmployeeJson;
        await accountant.request.patch(`/api/v1/employees/${before.id}`, {
          headers: await headers(accountant, { 'If-Match': `"${middle.version}"` }),
          data: { bankAccountNumber: before.bankAccountNumber }
        });
      }
      await accountant.context().close();
    }
  });
});
