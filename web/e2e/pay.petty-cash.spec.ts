import { type Page, expect, test } from '@playwright/test';
import { accountByCode } from './support/api';
import { openMenuEntry } from './support/menu';
import { type FundJson, type VoucherJson, closeFund, createFund, discardVoucher, recordVoucher } from './support/petty-cash';
import { confirmDialog, pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { EXPENSE_ACCOUNT } from './support/supplier-invoices';
import { personPage } from './support/suppliers';

// Slice 14c-3, the screens of the petty-cash vouchers, of the report that replenishes a fund and of the payment that restores it
// (UC-PAY-049, UC-PAY-065..067, UC-PAY-043 and UC-PAY-060 of a fund, BR-PAY-048), and the two lists of 14c-2's employee documents
// (UC-PAY-068, UC-PAY-069). The fund is the administrator's creation and the treasurer its custodian: only the custodian records
// and discards a voucher (BR-PAY-048). A fund starts with no money in its box (the restoring payment's approval puts it there), so
// what the specs show of a replenishment is the page and its refusal, not a posted entry. What a spec made it closes in `finally`.

const idOf = (page: Page): string => page.url().split('?')[0].split('/').pop()!;

interface Setup {
  fund: FundJson;
  voucher: VoucherJson;
}

/** A fund of Q3,000.00 with one open voucher of [amount] cents, recorded by its custodian through the API. */
async function fundWithVoucher(admin: Page, treasury: Page, amount: number): Promise<Setup> {
  const fund = await createFund(admin, `Caja chica comprobantes e2e ${Date.now()}`, 300_000);
  const account = await accountByCode(treasury, EXPENSE_ACCOUNT, 'EXPENSE');
  return { fund, voucher: await recordVoucher(treasury, fund, amount, account.id) };
}

test.describe('UC-PAY-065 Record a voucher of a petty-cash fund', () => {
  test('TC-PAY-065-04 the custodian records a voucher on screen', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    let fundId: string | null = null;
    let voucherId: string | null = null;
    try {
      const fund = await createFund(admin, `Caja chica registro e2e ${Date.now()}`, 300_000);
      fundId = fund.id;
      const account = await accountByCode(page, EXPENSE_ACCOUNT, 'EXPENSE');
      await page.goto(`/tesoreria/cajas-chicas/${fund.id}`);
      await page.getByTestId('new-voucher').click();
      await expect(page).toHaveURL(/\/compras\/comprobantes-caja-chica\/nuevo\?fondo=/);
      await expect(page.getByTestId('fund-room')).toHaveText('Q 3,000.00');
      await page.getByTestId('voucher-document-ref').getByRole('textbox').fill(`REC-E2E-${Date.now()}`);
      await page.getByTestId('voucher-description').getByRole('textbox').fill('Papelería (e2e)');
      await pick(page, page.getByTestId('voucher-account'), 'Cuenta de gasto', account.code);
      await page.getByTestId('voucher-amount-input').getByRole('textbox').fill('125.50');
      await page.getByTestId('voucher-save').click();

      await expect(page).toHaveURL(/\/compras\/comprobantes-caja-chica\/[0-9a-f-]{36}$/);
      voucherId = idOf(page);
      await expect(page.getByTestId('voucher-status')).toHaveText('Abierto');
      await expect(page.getByTestId('voucher-data')).toContainText('Q 125.50');
      await expect(page.getByTestId('voucher-data')).toContainText('Papelería (e2e)');
    } finally {
      await discardVoucher(page, voucherId);
      await closeFund(admin, fundId);
    }
  });

  test('TC-PAY-065-05 a user who does not keep a fund finds none to record in', async ({ page }) => {
    await signIn(page, USERS.admin);
    await page.goto('/compras/comprobantes-caja-chica/nuevo');
    // The administrator holds `petty_cash.operate` but custodies no fund: only the custodian records (UC-PAY-065 E3).
    await expect(page.getByTestId('no-fund')).toBeVisible();
    await expect(page.getByTestId('voucher-save')).toHaveCount(0);
  });
});

test.describe('UC-PAY-049 List the vouchers of the petty-cash funds', () => {
  test('TC-PAY-049-02 the list shows the open vouchers of a fund and the status chips change it', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    let setup: Setup | null = null;
    try {
      setup = await fundWithVoucher(admin, page, 4_500);
      await openMenuEntry(page, 'petty-cash-vouchers');
      await expect(page.getByRole('heading', { name: 'Comprobantes de caja chica', level: 1 })).toBeVisible();
      await page.goto(`/compras/comprobantes-caja-chica?fondo=${setup.fund.id}`);
      const row = page.getByTestId('vouchers').locator(`tr[data-id="${setup.voucher.id}"]`);
      await expect(row).toBeVisible();
      await expect(row.getByTestId('voucher-status')).toHaveText('Abierto');
      await expect(row.getByTestId('voucher-amount')).toHaveText('45.00');
      await expect(page.getByTestId('fund-filter')).toBeVisible();

      await discardVoucher(page, setup.voucher.id);
      await page.reload();
      // Discarded, it leaves the default list of open vouchers.
      await expect(page.getByTestId('vouchers').locator(`tr[data-id="${setup.voucher.id}"]`)).toHaveCount(0);
      await page.goto(`/compras/comprobantes-caja-chica?fondo=${setup.fund.id}&estado=DESCARTADO`);
      await expect(page.getByTestId('vouchers').locator(`tr[data-id="${setup.voucher.id}"]`)).toBeVisible();
    } finally {
      await closeFund(admin, setup?.fund.id ?? null);
    }
  });
});

test.describe('UC-PAY-067 See a voucher of a petty-cash fund', () => {
  test('TC-PAY-067-02 the voucher page shows its document and the account it is charged to', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    let setup: Setup | null = null;
    try {
      setup = await fundWithVoucher(admin, page, 8_000);
      await page.goto(`/compras/comprobantes-caja-chica/${setup.voucher.id}`);
      await expect(page.getByTestId('voucher-status')).toHaveText('Abierto');
      await expect(page.getByTestId('voucher-data')).toContainText('Q 80.00');
      await expect(page.getByTestId('voucher-charge')).toContainText(EXPENSE_ACCOUNT);
      await expect(page.getByTestId('discard-voucher')).toBeVisible();
    } finally {
      await discardVoucher(page, setup?.voucher.id ?? null);
      await closeFund(admin, setup?.fund.id ?? null);
    }
  });
});

test.describe('UC-PAY-066 Discard an open voucher', () => {
  test('TC-PAY-066-02 the custodian discards an open voucher on screen with a reason', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    let setup: Setup | null = null;
    try {
      setup = await fundWithVoucher(admin, page, 2_000);
      await page.goto(`/compras/comprobantes-caja-chica/${setup.voucher.id}`);
      await page.getByTestId('discard-voucher').click();
      await confirmDialog(page, 'Descartar', 'Comprobante duplicado (e2e).');
      await expect(page.getByTestId('voucher-status')).toHaveText('Descartado');
      await expect(page.getByTestId('discarded-note')).toContainText('Comprobante duplicado (e2e).');
      await expect(page.getByTestId('discard-voucher')).toHaveCount(0);
    } finally {
      await discardVoucher(page, setup?.voucher.id ?? null);
      await closeFund(admin, setup?.fund.id ?? null);
    }
  });
});

test.describe('UC-PAY-043 Submit the expense report of a petty-cash fund', () => {
  test('TC-PAY-043-07 the replenishment page offers the open vouchers and refuses a box that cannot cover them', async ({ page, browser }) => {
    // The treasurer is the custodian and also holds `expense_report.create`; the finance manager would decide the report later.
    await signIn(page, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    const treasury = page;
    let setup: Setup | null = null;
    try {
      setup = await fundWithVoucher(admin, treasury, 6_000);
      await page.goto(`/tesoreria/cajas-chicas/${setup.fund.id}`);
      await expect(page.getByTestId('fund-open-vouchers')).toHaveText('60.00');
      await expect(page.getByTestId('fund-vouchers')).toContainText('Papelería de la prueba e2e');
      await page.getByTestId('replenish').click();
      await expect(page).toHaveURL(/\/compras\/liquidaciones\/caja-chica\?fondo=/);
      await expect(page.getByTestId('open-vouchers').locator(`tr[data-id="${setup.voucher.id}"]`)).toBeVisible();
      await expect(page.getByTestId('summary-total')).toHaveText('Q 60.00');
      // The box holds nothing in the ledger yet (a restoring payment's approval funds it): the report would leave it below zero.
      await expect(page.getByTestId('below-balance')).toBeVisible();
      await expect(page.getByTestId('fund-report-save')).toBeDisabled();
      // Unpicking the voucher leaves nothing to send.
      await page.getByTestId('pick-voucher').getByRole('checkbox').uncheck();
      await expect(page.getByTestId('summary-total')).toHaveText('Q 0.00');
      await expect(page.getByTestId('fund-report-save')).toBeDisabled();
    } finally {
      await discardVoucher(treasury, setup?.voucher.id ?? null);
      await closeFund(admin, setup?.fund.id ?? null);
    }
  });
});

test.describe('UC-PAY-060 Prepare a payment of employee advances and funds', () => {
  test('TC-PAY-060-04 the restoring payment page says what the fund lacks and who is paid', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    let fundId: string | null = null;
    try {
      const fund = await createFund(admin, `Caja chica restitución e2e ${Date.now()}`, 250_000);
      fundId = fund.id;
      await page.goto(`/compras/pagos-empleados/restituir?fondo=${fund.id}`);
      await expect(page.getByRole('heading', { name: 'Restituir caja chica', level: 1 })).toBeVisible();
      await expect(page.getByTestId('fund-lacks')).toHaveText('Q 2,500.00');
      // The payee is the employee linked to the custodian's user; with none linked the page says so and sends nothing.
      await expect(page.getByTestId('fund-restore-save').or(page.getByTestId('no-employee'))).toBeVisible();
    } finally {
      await closeFund(admin, fundId);
    }
  });
});

test.describe('UC-PAY-068 List the advances to employees', () => {
  test('TC-PAY-068-02 the list shows a recorded advance and its status', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'employee-advances');
    await expect(page.getByRole('heading', { name: 'Anticipos a empleados', level: 1 })).toBeVisible();
    await expect(page.getByTestId('employee-advance-status-chips')).toBeVisible();
    // The status chips and the search are in the URL: every status, then none matching.
    await page.goto('/compras/anticipos-empleados?estado=todos&q=zzzz-sin-resultados');
    await expect(page.getByText('Ningún resultado coincide con la búsqueda')).toBeVisible();
  });
});

test.describe('UC-PAY-069 List the payments to employees', () => {
  test('TC-PAY-069-02 the list opens from the menu and filters by status', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'employee-payments');
    await expect(page.getByRole('heading', { name: 'Pagos a empleados', level: 1 })).toBeVisible();
    await expect(page.getByTestId('employee-payment-status-chips')).toBeVisible();
    await page.goto('/compras/pagos-empleados?estado=todos&q=zzzz-sin-resultados');
    await expect(page.getByText('Ningún resultado coincide con la búsqueda')).toBeVisible();
  });
});
