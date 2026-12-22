import { expect, test } from '@playwright/test';
import { SPEC_LEDGER, createBankAccount, freeLedger, freshNumber, ledgerAccount } from './support/bank-accounts';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

// The first company's two seeded bank accounts (db/seeds/100_demo_bank_accounts.sql) are only read. A bank account is never
// deleted (BR-TRE-003), so the specs that create one do it in the second company, on the ledger account SPEC_LEDGER, and
// deactivate it before and after: the uniqueness of the ledger account and the number holds among active accounts (BR-TRE-002).

test.describe('UC-TRE-001 and UC-TRE-002 Bank accounts and their page', () => {
  test('TC-TRE-001-01 list on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'bank-accounts');
    await expect(page.getByRole('heading', { name: 'Cuentas bancarias', level: 1 })).toBeVisible();
    const rows = page.getByTestId('bank-accounts').locator('tbody tr');
    await expect(rows).toHaveCount(2);
    await expect(rows.nth(0)).toContainText('BAC Monetaria quetzales');
    await expect(rows.nth(1)).toContainText('BI Monetaria principal');
    await expect(rows.nth(1)).toContainText('111020101');
    await expect(rows.nth(1).getByTestId('bank-account-state')).toHaveText('Activa');

    await page.getByLabel('Buscar por nombre, banco o número').fill('BAC');
    await expect(rows).toHaveCount(1);
    await expect(page).toHaveURL(/q=BAC/);
    await expect(rows.nth(0)).toContainText('BAC Credomatic');
    await rows.nth(0).getByTestId('bank-account-link').click();
    await expect(page.getByRole('heading', { name: 'BAC Monetaria quetzales', level: 1 })).toBeVisible();
  });

  test('TC-TRE-002-01 page on screen', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    await page.goto('/tesoreria/cuentas-bancarias');
    await page.getByTestId('bank-account-link').filter({ hasText: 'BI Monetaria principal' }).click();
    await expect(page.getByRole('heading', { name: 'BI Monetaria principal', level: 1 })).toBeVisible();
    await expect(page.getByTestId('bank-account-data')).toContainText('Banco Industrial');
    await expect(page.getByTestId('bank-account-data')).toContainText('000-123456-7');
    await expect(page.getByTestId('bank-account-data')).toContainText('Monetaria');
    await expect(page.getByTestId('ledger-account')).toContainText('111020101');
    await expect(page.getByTestId('edit')).toBeVisible();
    await expect(page.getByTestId('deactivate')).toBeVisible();

    const ledger = await ledgerAccount(page, '111020101');
    await page.getByTestId('open-ledger').click();
    await expect(page).toHaveURL(new RegExp(`/reportes/libro-mayor\\?cuenta=${ledger.id}`));
    await expect(page.getByTestId('ledger-account')).toContainText('111020101');

    // A reader (bank.read only) sees the page without its actions (UC-TRE-003 E1, UC-TRE-004 E1).
    const reader = await personPage(browser, USERS.auditor);
    await reader.goto('/tesoreria/cuentas-bancarias');
    await expect(reader.getByTestId('bank-accounts').locator('tbody tr')).toHaveCount(2);
    await expect(reader.getByTestId('new-bank-account')).toHaveCount(0);
    await reader.getByTestId('bank-account-link').filter({ hasText: 'BI Monetaria principal' }).click();
    await expect(reader.getByTestId('bank-account-data')).toContainText('000-123456-7');
    await expect(reader.getByTestId('bank-account-actions')).toHaveCount(0);
    await reader.context().close();
  });
});

test.describe('UC-TRE-003 and UC-TRE-004 Create and change bank accounts', () => {
  test('TC-TRE-003-01 create on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    await freeLedger(page);
    const name = `Internacional e2e ${Date.now()}`;
    try {
      await page.goto('/tesoreria/cuentas-bancarias');
      await page.getByTestId('new-bank-account').click();
      const dialog = page.locator('mat-dialog-container');
      await dialog.getByLabel('Nombre').fill(name);
      await dialog.locator('[data-field="bank"] mat-form-field').click();
      await page.getByRole('option', { name: 'Banco Internacional' }).click();
      await expect(dialog.getByTestId('bank-currency')).toHaveText('Quetzales (GTQ)');
      const number = dialog.getByLabel('Número de cuenta');
      await number.fill('12 AB');
      await dialog.getByTestId('save-bank-account').click();
      await expect(dialog).toContainText('Escriba solo dígitos, con espacios o guiones entre ellos.');
      await number.fill(freshNumber());
      await dialog.getByRole('combobox', { name: 'Cuenta contable' }).fill(SPEC_LEDGER);
      await page.getByRole('option').filter({ hasText: SPEC_LEDGER }).click();
      await dialog.getByTestId('save-bank-account').click();

      await expect(page.getByText('Se creó la cuenta bancaria.')).toBeVisible();
      await expect(page.getByRole('heading', { name, level: 1 })).toBeVisible();
      await expect(page.getByTestId('bank-account-state')).toHaveText('Activa');
      await expect(page.getByTestId('ledger-account')).toContainText(SPEC_LEDGER);

      await page.goto(`/tesoreria/cuentas-bancarias?q=${encodeURIComponent(name)}`);
      await expect(page.getByTestId('bank-accounts').locator('tbody tr')).toHaveCount(1);
      await expect(page.getByTestId('bank-account-link')).toHaveText(name);
    } finally {
      await freeLedger(page);
    }
  });

  test('TC-TRE-004-01 change on screen', async ({ page }) => {
    await signIn(page, USERS.admin2);
    await freeLedger(page);
    try {
      const account = await createBankAccount(page, `Por cambiar ${Date.now()}`);
      const renamed = `${account.name} operaciones`;
      await page.goto(`/tesoreria/cuentas-bancarias/${account.id}`);
      await page.getByTestId('edit').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('combobox', { name: 'Cuenta contable' })).toHaveValue(new RegExp(SPEC_LEDGER));
      await dialog.getByLabel('Nombre', { exact: true }).fill(renamed);
      await dialog.getByTestId('save-bank-account').click();
      await expect(page.getByText('Se guardó la cuenta bancaria.')).toBeVisible();
      await expect(page.getByRole('heading', { name: renamed, level: 1 })).toBeVisible();

      await page.goto(`/tesoreria/cuentas-bancarias?q=${encodeURIComponent(renamed)}`);
      await expect(page.getByTestId('bank-account-link')).toHaveText(renamed);

      // Deactivating goes through a confirmation and keeps the account listed, inactive (UC-TRE-004 A2, BR-TRE-003).
      await page.getByTestId('bank-account-link').click();
      await page.getByTestId('deactivate').click();
      await page.locator('mat-dialog-container').getByRole('button', { name: 'Desactivar' }).click();
      await expect(page.getByText('Se desactivó la cuenta bancaria.')).toBeVisible();
      await expect(page.getByTestId('bank-account-state')).toHaveText('Inactiva');
      await expect(page.getByTestId('activate')).toBeVisible();
      await page.goto(`/tesoreria/cuentas-bancarias?q=${encodeURIComponent(renamed)}&estado=inactivas`);
      await expect(page.getByTestId('bank-account-state')).toHaveText('Inactiva');
    } finally {
      await freeLedger(page);
    }
  });
});
