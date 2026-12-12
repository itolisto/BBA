import { expect, test } from '@playwright/test';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// Slice 20g. The demo company has no approved payroll run, so the screens are read as they stand: the month's two cuotas with nothing
// owed, and the reports' empty states. Nothing here writes; the payment and its void are the API tests' (TC-PRL-030-01, TC-PRL-032-01).

test.describe('UC-PRL-030..032, UC-PRL-043 Pagos de cuotas', () => {
  test('TC-PRL-043-02 The month owes IGSS and IRTRA, and the payments list is empty', async ({ page }) => {
    await signIn(page, USERS.hr);
    await openMenuEntry(page, 'payroll-contributions');
    await expect(page.getByRole('heading', { name: 'Pagos de cuotas', level: 1 })).toBeVisible();
    const due = page.getByTestId('due');
    await expect(due.getByTestId('due-row')).toHaveCount(2);
    await expect(due.locator('tr[data-kind="IGSS"]')).toBeVisible();
    await expect(due.locator('tr[data-kind="IRTRA"]')).toBeVisible();
    // Nothing is owed, so there is nothing to pay.
    await expect(page.getByTestId('pay-contribution')).toHaveCount(0);
  });
});

test.describe('UC-PRL-033..035, UC-PRL-044 Reportes de nómina', () => {
  test('TC-PRL-034-02 The IGSS payroll of a month, with its file', async ({ page }) => {
    await signIn(page, USERS.hr);
    await openMenuEntry(page, 'payroll-reports');
    await expect(page.getByRole('heading', { name: 'Reportes de nómina', level: 1 })).toBeVisible();
    await page.getByTestId('report-kind').click();
    await page.getByRole('option', { name: 'Planilla del IGSS' }).click();
    await expect(page.getByText('Sin datos')).toBeVisible();
    await expect(page.getByTestId('download-csv')).toBeVisible();
  });

  test('TC-PRL-044-02 The certificate asks for an employee first', async ({ page }) => {
    await signIn(page, USERS.hr);
    await page.goto('/nomina/reportes');
    await page.getByTestId('report-kind').click();
    await page.getByRole('option', { name: 'Constancia de retención de ISR' }).click();
    await expect(page.getByText('Elija un reporte')).toBeVisible();
    await expect(page.getByTestId('report-employee')).toBeVisible();
    await expect(page.getByTestId('download-csv')).toHaveCount(0);
  });
});
