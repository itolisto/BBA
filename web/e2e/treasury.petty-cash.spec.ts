import { type Page, expect, test } from '@playwright/test';
import { openMenuEntry } from './support/menu';
import { closeFund, createFund, freeAccount } from './support/petty-cash';
import { confirmDialog, pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 14c-3, the screens of the petty-cash funds (UC-TRE-032..035, BR-TRE-019). What a spec creates it closes in `finally`, while
// the fund's ledger balance is 0 (support/petty-cash.ts).

const idOf = (page: Page): string => page.url().split('?')[0].split('/').pop()!;

test.describe('UC-TRE-034 Create a petty-cash fund', () => {
  test('TC-TRE-034-02 create a fund on screen and open its page', async ({ page }) => {
    await signIn(page, USERS.admin);
    let fundId: string | null = null;
    try {
      const name = `Caja chica e2e ${Date.now()}`;
      await openMenuEntry(page, 'petty-cash-funds');
      await expect(page.getByRole('heading', { name: 'Fondos de caja chica', level: 1 })).toBeVisible();
      await page.getByTestId('new-fund').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: 'Nuevo fondo de caja chica' })).toBeVisible();
      await dialog.getByTestId('fund-name').getByRole('textbox').fill(name);
      await pick(page, dialog, 'Cuenta de caja', (await freeAccount(page)).code);
      await pick(page, dialog, 'Sucursal', 'ASTRA Zona 12');
      await pick(page, dialog, 'Custodio', USERS.treasury);
      await dialog.getByTestId('fund-amount-input').getByRole('textbox').fill('5000.00');
      await dialog.getByTestId('save-fund').click();

      await expect(page).toHaveURL(/\/tesoreria\/cajas-chicas\/[0-9a-f-]{36}$/);
      fundId = idOf(page);
      await expect(page.getByTestId('fund-status')).toHaveText('Activo');
      await expect(page.getByTestId('fund-data')).toContainText('Q 5,000.00');
      await expect(page.getByTestId('fund-ledger-balance')).toHaveText('0.00');
    } finally {
      await closeFund(page, fundId);
    }
  });
});

test.describe('UC-TRE-032 List the petty-cash funds', () => {
  test('TC-TRE-032-02 the list shows the active funds and opens a fund', async ({ page }) => {
    await signIn(page, USERS.admin);
    let fundId: string | null = null;
    try {
      const fund = await createFund(page, `Caja chica lista e2e ${Date.now()}`, 300_000);
      fundId = fund.id;
      await page.goto('/tesoreria/cajas-chicas');
      const row = page.getByTestId('funds').locator(`tr[data-id="${fund.id}"]`);
      await expect(row).toBeVisible();
      await expect(row.getByTestId('fund-status')).toHaveText('Activo');
      await expect(row.getByTestId('fund-amount')).toHaveText('3,000.00');
      await row.getByTestId('fund-link').click();
      await expect(page).toHaveURL(new RegExp(`/tesoreria/cajas-chicas/${fund.id}$`));

      // Once closed, the fund leaves the default list and shows under "Cerrado".
      await closeFund(page, fund.id);
      await page.goto('/tesoreria/cajas-chicas');
      await expect(page.getByTestId('funds').locator(`tr[data-id="${fund.id}"]`)).toHaveCount(0);
      await page.goto('/tesoreria/cajas-chicas?estado=CERRADO');
      await expect(page.getByTestId('funds').locator(`tr[data-id="${fund.id}"]`)).toBeVisible();
    } finally {
      await closeFund(page, fundId);
    }
  });
});

test.describe('UC-TRE-033 See a petty-cash fund', () => {
  test('TC-TRE-033-02 the fund page shows its position and the actions of who may', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    const treasury = await personPage(browser, USERS.treasury);
    let fundId: string | null = null;
    try {
      const fund = await createFund(page, `Caja chica página e2e ${Date.now()}`, 200_000);
      fundId = fund.id;
      await page.goto(`/tesoreria/cajas-chicas/${fund.id}`);
      await expect(page.getByTestId('fund-position')).toBeVisible();
      await expect(page.getByTestId('fund-open-vouchers')).toHaveText('0.00');
      await expect(page.getByTestId('fund-lacks')).toHaveText('2,000.00');
      await expect(page.getByTestId('fund-vouchers')).toHaveCount(0);
      // The administrator configures; with nothing open the fund is not replenished, but it may be restored.
      await expect(page.getByTestId('edit-fund')).toBeVisible();
      await expect(page.getByTestId('close-fund')).toBeEnabled();
      await expect(page.getByTestId('replenish')).toHaveCount(0);
      await expect(page.getByTestId('restore')).toBeVisible();

      // The treasurer reads the fund and records vouchers, but does not configure it.
      await treasury.goto(`/tesoreria/cajas-chicas/${fund.id}`);
      await expect(treasury.getByTestId('new-voucher')).toBeVisible();
      await expect(treasury.getByTestId('edit-fund')).toHaveCount(0);
      await expect(treasury.getByTestId('close-fund')).toHaveCount(0);
    } finally {
      await closeFund(page, fundId);
    }
  });
});

test.describe('UC-TRE-035 Change a petty-cash fund or close it', () => {
  test('TC-TRE-035-02 edit the amount on screen and close the empty fund', async ({ page }) => {
    await signIn(page, USERS.admin);
    let fundId: string | null = null;
    try {
      const fund = await createFund(page, `Caja chica cierre e2e ${Date.now()}`, 100_000);
      fundId = fund.id;
      await page.goto(`/tesoreria/cajas-chicas/${fund.id}`);
      await page.getByTestId('edit-fund').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('fund-fixed')).toBeVisible();
      await dialog.getByTestId('fund-amount-input').getByRole('textbox').fill('2500.00');
      await dialog.getByTestId('save-fund').click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByTestId('fund-data')).toContainText('Q 2,500.00');

      // The box holds nothing and nothing is open: it closes, and closed is final.
      await page.getByTestId('close-fund').click();
      await confirmDialog(page, 'Cerrar fondo');
      await expect(page.getByTestId('fund-status')).toHaveText('Cerrado');
      await expect(page.getByTestId('closed-note')).toBeVisible();
      await expect(page.getByTestId('edit-fund')).toHaveCount(0);
      await expect(page.getByTestId('close-fund')).toHaveCount(0);
    } finally {
      await closeFund(page, fundId);
    }
  });
});
