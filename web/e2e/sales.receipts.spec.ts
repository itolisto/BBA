import { type Page, expect, test } from '@playwright/test';
import { today } from './support/api';
import { type AgingTotals, expectAgingChart } from './support/charts';
import { choose } from './support/inventory';
import { confirmDialog } from './support/purchase-orders';
import { bankAccountByName } from './support/bank-movements';
import { RECON_BANK, importLines, lineReference, resetStatements } from './support/reconciliation';
import {
  type ReceiptJson,
  freshReceiptReference,
  receiptByReference,
  receiptOf,
  recordReceipt,
  returnCheque,
  voidReceipts,
  voidReturns
} from './support/receipts';
import { CREDIT_CUSTOMER, SALE_SERVICE, type SaleJson, customerByName, issueSale, money, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { PAYING_BANK, payingBankId } from './support/supplier-payments';
import { personPage } from './support/suppliers';
import { menuIds, openMenuEntry } from './support/menu';

// Increment 7b-2 (UC-SAL-006..010) in the first demo company. The seller (ventas@) issues fresh credit sales of the delivery service
// SV-001 (Q25.00 a unit, no stock) to the seeded credit customer through the API; the treasurer (tesoreria@: receipt.create and
// bank.read) records the receipts; the finance manager (finanzas@: receipt.void, sale.void) voids them. In `finally` the receipts
// are voided first, then the sales (a sale a posted receipt applies to cannot be voided, UC-SAL-004 E6): nothing is deleted, and the
// voids give the sales and the customer their balances back. The e2e stack's simulated certifier certifies by default.

/** A certified credit sale of [units] delivery services to the seeded credit customer, as the seller. */
async function creditSale(page: Page, customerId: string, units: number, saleDate?: string): Promise<SaleJson> {
  const sale = await issueSale(page, { customerId, condition: 'CREDITO', lines: [{ code: SALE_SERVICE, units }], saleDate });
  expect(sale.felStatus).toBe('CERTIFICADO');
  return sale;
}

/**
 * Yesterday when it is in this month (its period is open like today's), so the first sale is due a day earlier; otherwise today, and
 * the two sales share a due date and keep their order of issue (the list's last sort key is the id, a UUIDv7).
 */
function earlierDate(): string | undefined {
  const [year, month, day] = today().split('-').map(Number);
  if (day === 1) return undefined;
  return `${year}-${String(month).padStart(2, '0')}-${String(day - 1).padStart(2, '0')}`;
}

/** DD/MM/YYYY of today, as the screens write it. */
const shown = (iso: string): string => iso.split('-').reverse().join('/');

/** The paying bank account's option as the select writes it ("BI Monetaria principal · Banco Industrial 000-123456-7"). */
async function bankOption(page: Page): Promise<string> {
  const answer = await page.request.get(`/api/v1/bank-accounts/${await payingBankId(page)}`);
  if (!answer.ok()) return PAYING_BANK;
  const bank = (await answer.json()) as { name: string; bankName: string; accountNumber: string };
  return `${bank.name} · ${bank.bankName} ${bank.accountNumber}`;
}

/** The customer's row of the aging at today, as the API answers it to [page]'s user. */
async function agingRow(page: Page, customerId: string): Promise<{ total: number; current: number }> {
  const answer = await page.request.get(`/api/v1/receivables?customerId=${customerId}`);
  return ((await answer.json()) as { items: { total: number; current: number }[] }).items[0];
}

test.describe('UC-SAL-006 See the receivables aged by customer', () => {
  test('TC-SAL-006-01 receivables on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await creditSale(page, customer.id, 4);
      const treasury = await personPage(browser, USERS.treasury);
      const expected = await agingRow(treasury, customer.id);
      // Sold today on 30 days of credit: the sale is under "Corriente".
      expect(expected.current).toBeGreaterThanOrEqual(sale.total);

      await openMenuEntry(treasury, 'receivables');
      await expect(treasury.getByRole('heading', { name: 'Saldos por cobrar', level: 1 })).toBeVisible();
      await expect(treasury.getByTestId('tile-total')).toBeVisible();
      // One total tile: the chart shows the buckets (SALES-04).
      await expect(treasury.getByTestId('tile-current')).toHaveCount(0);
      await expect(treasury.getByTestId('totals-row')).toBeVisible();
      const row = treasury.getByTestId('receivables').locator(`tbody tr[data-customer="${customer.code}"]`);
      await expect(row.getByTestId('row-total')).toHaveText(money(expected.total));
      await expect(row.locator('td[data-bucket="current"]')).toHaveText(money(expected.current));

      // "Descargar CSV" (A4): the same report as a file, named by its date.
      const download = treasury.waitForEvent('download');
      await treasury.getByTestId('csv').getByRole('button').click();
      expect((await download).suggestedFilename()).toBe(`antiguedad-cuentas-por-cobrar-${today()}.csv`);

      // "Cobrar" opens the receipt page with the customer chosen and its open sales (UC-SAL-009 A1).
      await row.getByTestId('collect-customer').click();
      await expect(treasury).toHaveURL(new RegExp(`/ventas/cobros/nuevo\\?cliente=${customer.id}`));
      await expect(treasury.getByTestId('receipt-customer').getByRole('combobox')).toHaveValue(new RegExp(CREDIT_CUSTOMER.slice(0, 20)));
      await expect(treasury.getByTestId('receipt-sales').locator(`tr[data-sale="${sale.number}"]`)).toHaveCount(1);

      // The customer's name opens its open sales: "Facturas de venta" with the customer and "Con saldo".
      await treasury.goto('/ventas/cuentas-por-cobrar');
      await row.getByTestId('customer-sales-link').click();
      await expect(treasury).toHaveURL(new RegExp(`/ventas\\?.*cliente=${customer.id}`));
      await expect(treasury).toHaveURL(/saldo=si/);
      await expect(treasury.getByTestId('sales').locator(`tbody tr[data-number="${sale.number}"]`)).toHaveCount(1);

      // The auditor reads the report (sale.read) and records no receipt.
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto('/ventas/cuentas-por-cobrar');
      await expect(auditor.getByTestId('receivables').locator(`tbody tr[data-customer="${customer.code}"]`)).toHaveCount(1);
      await expect(auditor.getByTestId('collect-customer')).toHaveCount(0);
      await auditor.context().close();
      await treasury.context().close();
    } finally {
      await voidSales(finance, [sale?.id ?? null]);
    }
  });

  test('TC-SAL-006-07 print', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await creditSale(page, customer.id, 3);
      const treasury = await personPage(browser, USERS.treasury);
      // Counts the calls to the browser's print dialog instead of opening it (a headless browser has none to show).
      await treasury.addInitScript(() => {
        (window as unknown as { printed: number }).printed = 0;
        window.print = () => {
          (window as unknown as { printed: number }).printed++;
        };
      });
      await treasury.goto('/ventas/cuentas-por-cobrar');
      await expect(treasury.getByTestId('receivables').locator(`tbody tr[data-customer="${customer.code}"]`)).toHaveCount(1);
      await treasury.getByTestId('print').getByRole('button').click();
      await expect.poll(() => treasury.evaluate(() => (window as unknown as { printed: number }).printed)).toBe(1);
      await treasury.emulateMedia({ media: 'print' });
      await expect(treasury.getByTestId('print-head')).toContainText('Empresa Demo, S.A.');
      await expect(treasury.getByTestId('print-head')).toContainText('Saldos por cobrar');
      await expect(treasury.getByTestId('print-head')).toContainText(`Antigüedad de saldos · Al ${shown(today())}`);
      await expect(treasury.getByTestId('receivables').locator(`tbody tr[data-customer="${customer.code}"]`)).toBeVisible();
      await expect(treasury.getByTestId('totals-row')).toBeVisible();
      await expect(treasury.getByTestId('print')).toBeHidden();
      await expect(treasury.getByTestId('csv')).toBeHidden();
      await expect(treasury.getByTestId('as-of')).toBeHidden();
      await expect(treasury.getByTestId('receivables-tiles')).toBeHidden();
      await treasury.context().close();
    } finally {
      await voidSales(finance, [sale?.id ?? null]);
    }
  });
  test('TC-SAL-006-10 the chart of the buckets', async ({ page, browser }) => {
    // Departure from the test case: no sale more than 30 days overdue can be issued on a fresh stack (a sale is dated within the
    // certifier's tolerance of today, BR-SAL-008), so the second customer's sale is current too. The chart is compared with the
    // API's `totals` whatever their buckets hold, and with a page of one row, which must not change them.
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const sales: (string | null)[] = [];
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      const second = await customerByName(page, 'Fundación Educativa Maya');
      sales.push((await creditSale(page, customer.id, 2)).id);
      sales.push((await creditSale(page, second.id, 1)).id);
      const treasury = await personPage(browser, USERS.treasury);
      const totalsOf = async (query: string): Promise<AgingTotals> =>
        ((await (await treasury.request.get(`/api/v1/receivables${query}`)).json()) as { totals: AgingTotals }).totals;
      const totals = await totalsOf('');
      // `totals` are every row's, not the page's: a page of one row answers the same five amounts.
      expect(await totalsOf('?size=1')).toEqual(totals);

      await treasury.goto('/ventas/cuentas-por-cobrar');
      await expect(treasury.getByTestId('aging-chart').getByRole('heading', { name: 'Antigüedad', exact: true })).toBeVisible();
      await expectAgingChart(treasury, totals, { bucketTiles: false });

      // Filtered by one customer (A2): the chart is that customer's, and its title names it.
      await treasury.goto(`/ventas/cuentas-por-cobrar?cliente=${customer.id}`);
      await expect(treasury.getByTestId('aging-chart').getByRole('heading', { name: `Antigüedad de ${CREDIT_CUSTOMER}` })).toBeVisible();
      await expectAgingChart(treasury, await totalsOf(`?customerId=${customer.id}`), { bucketTiles: false });
      await treasury.context().close();
    } finally {
      await voidSales(finance, sales);
    }
  });
});

test.describe('UC-SAL-007 List receipts', () => {
  test('TC-SAL-007-01 list on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let receipt: ReceiptJson | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await creditSale(page, customer.id, 4);
      const treasury = await personPage(browser, USERS.treasury);
      receipt = await recordReceipt(treasury, { customerId: customer.id, applications: [{ saleId: sale.id, amount: 6_000 }] });
      await treasury.context().close();

      const accountant = await personPage(browser, USERS.contador);
      await openMenuEntry(accountant, 'receipts');
      await expect(accountant.getByRole('heading', { name: 'Cobros', level: 1 })).toBeVisible();
      await accountant.getByTestId('receipt-search').getByRole('searchbox').fill(receipt.reference!.toLowerCase());
      await expect(accountant).toHaveURL(/q=/);
      const rows = accountant.getByTestId('receipts').locator('tbody tr');
      await expect(rows).toHaveCount(1);
      const row = rows.first();
      await expect(row).toHaveAttribute('data-number', receipt.number);
      await expect(row.getByTestId('receipt-customer')).toContainText(CREDIT_CUSTOMER);
      await expect(row.getByTestId('receipt-form')).toHaveText('Transferencia');
      // The accountant holds no bank.read: the API names no account and the list says only "Banco" (2026-11-25).
      await expect(row.getByTestId('receipt-account')).toHaveText('Banco');
      await expect(row.getByTestId('receipt-amount')).toHaveText(money(6_000));
      await expect(row.getByTestId('receipt-status')).toHaveText('Contabilizado');
      await expect(accountant.getByTestId('new-receipt')).toBeVisible();

      await row.getByTestId('receipt-link').click();
      await expect(accountant).toHaveURL(new RegExp(`/ventas/cobros/${receipt.id}$`));
      await expect(accountant.getByRole('heading', { name: receipt.number, level: 1 })).toBeVisible();
      await accountant.context().close();

      // The auditor reads the receipts and records none; the seller sees no "Cobros" (no receipt.read).
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto(`/ventas/cobros?q=${receipt.number}`);
      await expect(auditor.getByTestId('receipts').locator(`tbody tr[data-number="${receipt.number}"]`)).toHaveCount(1);
      await expect(auditor.getByTestId('new-receipt')).toHaveCount(0);
      await auditor.context().close();
      const ids = await menuIds(page);
      expect(ids).toContain('sale-invoices');
      expect(ids).not.toContain('receipts');
    } finally {
      await voidReceipts(finance, [receipt?.id ?? null]);
      await voidSales(finance, [sale?.id ?? null]);
    }
  });
});

test.describe('UC-SAL-008 See a receipt', () => {
  test('TC-SAL-008-01 receipt page on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const sales: SaleJson[] = [];
    let receipt: ReceiptJson | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sales.push(await creditSale(page, customer.id, 4), await creditSale(page, customer.id, 2));
      const [first, second] = sales;
      const treasury = await personPage(browser, USERS.treasury);
      receipt = await recordReceipt(treasury, {
        customerId: customer.id,
        applications: [
          { saleId: first.id, amount: first.total },
          { saleId: second.id, amount: 3_000 }
        ]
      });

      await finance.goto(`/ventas/cobros?q=${receipt.number}`);
      await finance.getByTestId('receipts').getByTestId('receipt-link').click();
      await expect(finance.getByRole('heading', { name: receipt.number, level: 1 })).toBeVisible();
      await expect(finance.getByTestId('receipt-status')).toHaveText('Contabilizado');
      await expect(finance.getByTestId('receipt-data')).toContainText(CREDIT_CUSTOMER);
      await expect(finance.getByTestId('receipt-data')).toContainText(PAYING_BANK);
      await expect(finance.getByTestId('receipt-amount')).toHaveText(`Q ${money(first.total + 3_000)}`);
      const applications = finance.getByTestId('receipt-applications');
      const one = applications.locator(`tr[data-sale="${first.number}"]`);
      const two = applications.locator(`tr[data-sale="${second.number}"]`);
      await expect(one.getByTestId('line-amount')).toHaveText(money(first.total));
      await expect(one.getByTestId('line-balance')).toHaveText(money(0));
      await expect(two.getByTestId('line-amount')).toHaveText(money(3_000));
      await expect(two.getByTestId('line-balance')).toHaveText(money(second.total - 3_000));
      await expect(finance.getByTestId('entry-link')).toHaveText(receipt.entry.number);
      // The finance manager voids receipts; the treasurer, who recorded it, does not.
      await expect(finance.getByTestId('void-receipt')).toBeVisible();
      await treasury.goto(`/ventas/cobros/${receipt.id}`);
      await expect(treasury.getByRole('heading', { name: receipt.number, level: 1 })).toBeVisible();
      await expect(treasury.getByTestId('void-receipt')).toHaveCount(0);
      await treasury.context().close();

      // A sale's link opens its page.
      await one.getByTestId('sale-link').click();
      await expect(finance).toHaveURL(new RegExp(`/ventas/${first.id}$`));
      await expect(finance.getByRole('heading', { name: first.number, level: 1 })).toBeVisible();
    } finally {
      await voidReceipts(finance, [receipt?.id ?? null]);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});

test.describe('UC-SAL-009 Record a receipt', () => {
  test("TC-SAL-009-01 record from the customer's page on screen", async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const sales: SaleJson[] = [];
    const reference = freshReceiptReference();
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      // Two sales of Q100.00 and Q50.00, the first due earlier (or issued first): "oldest first" fills it before the second.
      sales.push(await creditSale(page, customer.id, 4, earlierDate()), await creditSale(page, customer.id, 2));
      const [first, second] = sales;
      const treasury = await personPage(browser, USERS.treasury);
      const before = (await customerByName(treasury, CREDIT_CUSTOMER)).receivablesBalance!;

      // UC-CLI-002 A3 (7b-2): the customer's section "Ventas y cuentas por cobrar" and "Registrar cobro".
      await treasury.goto(`/socios/clientes/${customer.id}`);
      await expect(treasury.getByTestId('customer-sales')).toBeVisible();
      await expect(treasury.getByTestId('customer-aging')).toBeVisible();
      await treasury.getByTestId('collect-customer').click();
      await expect(treasury).toHaveURL(new RegExp(`/ventas/cobros/nuevo\\?cliente=${customer.id}`));
      await expect(treasury.getByTestId('receipt-customer').getByRole('combobox')).toHaveValue(new RegExp(CREDIT_CUSTOMER.slice(0, 20)));
      const lines = treasury.getByTestId('receipt-sales');
      const one = lines.locator(`tr[data-sale="${first.number}"]`);
      const two = lines.locator(`tr[data-sale="${second.number}"]`);
      await expect(one).toHaveCount(1);
      await expect(two).toHaveCount(1);

      await choose(treasury, treasury.getByTestId('receipt-form'), 'Transferencia');
      await choose(treasury, treasury.getByTestId('receipt-bank'), await bankOption(treasury));
      await expect(treasury.getByTestId('receipt-reference').getByRole('textbox')).toBeVisible();
      await treasury.getByTestId('receipt-reference').getByRole('textbox').fill(reference);
      // Q120.00 received, below the two balances' sum: the page fills the older one first, the second in part.
      await treasury.getByTestId('receipt-amount').locator('input').fill('120.00');
      await expect(one.getByTestId('line-amount').locator('input')).toHaveValue(money(first.total));
      await expect(two.getByTestId('line-amount').locator('input')).toHaveValue(money(12_000 - first.total));
      // An amount typed on a line is never overwritten by a change of the amount received (parity P1, 2026-11-25) ...
      await two.getByTestId('line-amount').locator('input').fill('5.00');
      await treasury.getByTestId('receipt-amount').locator('input').fill('130.00');
      await expect(one.getByTestId('line-amount').locator('input')).toHaveValue(money(first.total));
      await expect(two.getByTestId('line-amount').locator('input')).toHaveValue('5.00');
      // ... until "Aplicar a las más antiguas" spreads again, from then on.
      await treasury.getByTestId('receipt-amount').locator('input').fill('120.00');
      await treasury.getByTestId('spread').getByRole('button').click();
      await expect(one.getByTestId('line-amount').locator('input')).toHaveValue(money(first.total));
      await expect(two.getByTestId('line-amount').locator('input')).toHaveValue(money(12_000 - first.total));
      await expect(treasury.getByTestId('applied-total')).toHaveText(`Q ${money(12_000)}`);
      await expect(treasury.getByTestId('unapplied-total')).toHaveText(`Q ${money(0)}`);
      await treasury.getByTestId('send-receipt').getByRole('button').click();
      await expect(treasury.getByRole('dialog')).toContainText(CREDIT_CUSTOMER);
      await confirmDialog(treasury, 'Registrar cobro');

      await expect(treasury.getByText(/Se registró el cobro REC-\d{4}-\d{6} por Q 120\.00 con la partida IN-\d{4}-\d{6}\./)).toBeVisible();
      await expect(treasury).toHaveURL(/\/ventas\/cobros\/[0-9a-f-]{36}$/);
      const number = (await treasury.getByRole('heading', { level: 1 }).textContent())!.trim();
      const applications = treasury.getByTestId('receipt-applications');
      await expect(applications.locator(`tr[data-sale="${first.number}"]`).getByTestId('line-balance')).toHaveText(money(0));
      await expect(applications.locator(`tr[data-sale="${second.number}"]`).getByTestId('line-amount')).toHaveText(
        money(12_000 - first.total)
      );
      await expect(applications.locator(`tr[data-sale="${second.number}"]`).getByTestId('line-balance')).toHaveText(
        money(first.total + second.total - 12_000)
      );

      // Back on the customer's page: "Saldo CxC" lower and the receipt under "Cobros".
      await treasury.goto(`/socios/clientes/${customer.id}`);
      await expect(treasury.getByTestId('receivables-balance')).toHaveText(`Q ${money(before - 12_000)}`);
      await expect(treasury.getByTestId('latest-receipts').locator(`tr[data-number="${number}"]`)).toHaveCount(1);

      // The first sale reads "Pagada" and lists the receipt; it can be voided, and the confirmation says what would be owed back.
      await treasury.goto(`/ventas/${first.id}`);
      await expect(treasury.getByTestId('sale-paid')).toHaveText('Pagada');
      await expect(treasury.getByTestId('sale-receipts').locator(`tr[data-number="${number}"]`)).toHaveCount(1);
      await finance.goto(`/ventas/${first.id}`);
      await expect(finance.getByTestId('void-blocked')).toHaveCount(0);
      await finance.getByTestId('void-sale').getByRole('button').click();
      await expect(finance.getByRole('dialog')).toContainText(`Q ${money(first.total)} cobrados quedarán por devolver al cliente.`);
      await finance.getByRole('dialog').getByRole('button', { name: 'Cancelar', exact: true }).click();

      // "Facturas de venta": the first "Pagada", the second with the rest as "Saldo".
      await treasury.goto(`/ventas?cliente=${customer.id}`);
      const list = treasury.getByTestId('sales');
      await expect(list.locator(`tr[data-number="${first.number}"]`).getByTestId('sale-paid')).toHaveText('Pagada');
      await expect(list.locator(`tr[data-number="${second.number}"]`).getByTestId('sale-balance')).toHaveText(
        money(first.total + second.total - 12_000)
      );
      await expect(list.locator(`tr[data-number="${second.number}"]`).getByTestId('sale-paid')).toHaveCount(0);
      await treasury.context().close();

      // The seller sees the sale's balance and not its receipts (no receipt.read).
      await page.goto(`/ventas/${second.id}`);
      await expect(page.getByTestId('sale-balance')).toHaveText(`Q ${money(first.total + second.total - 12_000)}`);
      await expect(page.getByTestId('sale-receipts')).toHaveCount(0);
    } finally {
      const recorded = await receiptByReference(finance, reference);
      await voidReceipts(finance, [recorded?.id ?? null]);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});

test.describe('UC-SAL-010 Void a receipt', () => {
  test('TC-SAL-010-01 void on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let receipt: ReceiptJson | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      sale = await creditSale(page, customer.id, 4);
      const treasury = await personPage(browser, USERS.treasury);
      receipt = await recordReceipt(treasury, { customerId: customer.id, applications: [{ saleId: sale.id, amount: sale.total }] });
      // The treasurer records receipts and does not void them.
      await treasury.goto(`/ventas/cobros/${receipt.id}`);
      await expect(treasury.getByRole('heading', { name: receipt.number, level: 1 })).toBeVisible();
      await expect(treasury.getByTestId('void-receipt')).toHaveCount(0);
      await treasury.context().close();

      await finance.goto(`/ventas/cobros/${receipt.id}`);
      await finance.getByTestId('void-receipt').click();
      await expect(finance.getByRole('dialog')).toContainText(receipt.entry.number);
      await confirmDialog(finance, 'Anular cobro', 'Se aplicó al cliente equivocado.');
      await expect(finance.getByText(`Se anuló el cobro ${receipt.number}.`)).toBeVisible();
      await expect(finance.getByTestId('receipt-status')).toHaveText('Anulado');
      await expect(finance.getByTestId('voided-note')).toContainText('Se aplicó al cliente equivocado.');
      await expect(finance.getByTestId('reversal-link')).toHaveText(/RV-\d{4}-\d{6}/);
      await expect(finance.getByTestId('void-receipt')).toHaveCount(0);

      // The sale's balance is back to its total and "Anular venta" is enabled again.
      await finance.goto(`/ventas/${sale.id}`);
      await expect(finance.getByTestId('sale-balance')).toHaveText(`Q ${money(sale.total)}`);
      await expect(finance.getByTestId('void-sale').getByRole('button')).toBeEnabled();
      await expect(finance.getByTestId('void-blocked')).toHaveCount(0);
    } finally {
      await voidReceipts(finance, [receipt?.id ?? null]);
      await voidSales(finance, [sale?.id ?? null]);
    }
  });
});

/** A cheque's number no other receipt of the run has (UC-SAL-009 E2: letters, digits and dashes). */
const freshCheque = (): string => `CHQ-E2E-${Date.now()}`;

test.describe('UC-SAL-011 Record a returned cheque', () => {
  test('TC-SAL-011-01 return on screen', async ({ page, browser }) => {
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let receipt: ReceiptJson | null = null;
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      sale = await creditSale(seller, customer.id, 4);
      await signIn(page, USERS.treasury);
      const cheque = freshCheque();
      receipt = await recordReceipt(page, {
        customerId: customer.id,
        form: 'CHEQUE',
        reference: cheque,
        applications: [{ saleId: sale.id, amount: sale.total }]
      });

      await page.goto(`/ventas/cobros/${receipt.id}`);
      await expect(page.getByRole('heading', { name: receipt.number, level: 1 })).toBeVisible();
      await page.getByTestId('return-receipt').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('return-receipt')).toContainText(cheque);
      // The sale it reopens, with its balance after the return: back to its total.
      await expect(
        dialog.getByTestId('return-sales').locator(`tr[data-sale="${sale.number}"]`).getByTestId('return-balance-after')
      ).toHaveText(money(sale.total));
      await dialog
        .getByTestId('return-reason')
        .getByRole('textbox')
        .fill('Banco Industrial devolvió el cheque por fondos insuficientes (e2e).');
      await dialog.getByTestId('confirm-return').getByRole('button').click();

      await expect(
        page.getByText(
          new RegExp(
            `Se registró el cheque devuelto del cobro ${receipt.number} con la partida EG-\\d{4}-\\d{6}; las facturas quedaron pendientes de cobro\\.`
          )
        )
      ).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByTestId('receipt-status')).toHaveText('Devuelto');
      await expect(page.getByTestId('returned-note')).toContainText('Banco Industrial devolvió el cheque');
      await expect(page.getByTestId('receipt-returns').getByTestId('return-status')).toHaveText('Registrada');
      await expect(page.getByTestId('return-receipt')).toHaveCount(0);

      // The sale's page shows its balance back and the receipt "Devuelto".
      await page.goto(`/ventas/${sale.id}`);
      await expect(page.getByTestId('sale-balance')).toContainText(money(sale.total));
      await expect(
        page.getByTestId('sale-receipts').locator(`tr[data-number="${receipt.number}"]`).getByTestId('receipt-status')
      ).toHaveText('Devuelto');

      // The finance manager sees "Anular devolución"; "Anular cobro" is disabled with the reason.
      await finance.goto(`/ventas/cobros/${receipt.id}`);
      await expect(finance.getByTestId('void-return').getByRole('button')).toBeEnabled();
      await expect(finance.getByTestId('void-receipt').getByRole('button')).toBeDisabled();
      await expect(finance.getByTestId('void-barred')).toContainText('El cheque fue devuelto: anule primero la devolución.');
    } finally {
      await voidReturns(finance, [receipt?.id ?? null]);
      await voidReceipts(finance, [receipt?.id ?? null]);
      await voidSales(finance, [sale?.id ?? null]);
    }
  });
  test("TC-SAL-011-18 a return from the bank's debit line on screen", async ({ page, browser }) => {
    // UC-SAL-011 A1: a cheque receipt into "BAC Monetaria quetzales" (the reconciliation's account, support/reconciliation.ts),
    // the bank's debit of the same amount on BAC's statement, and the return recorded from that line, matched with it at once.
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    const reference = lineReference('DEV');
    let sale: SaleJson | null = null;
    let receipt: ReceiptJson | null = null;
    await resetStatements(browser);
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      sale = await creditSale(seller, customer.id, 3);
      await signIn(page, USERS.treasury);
      const cheque = freshCheque();
      receipt = await recordReceipt(page, {
        customerId: customer.id,
        form: 'CHEQUE',
        reference: cheque,
        bankAccountId: (await bankAccountByName(page, RECON_BANK)).id,
        applications: [{ saleId: sale.id, amount: sale.total }]
      });
      const statement = await importLines(page, [{ amount: -sale.total, reference, description: `CHEQUE DEVUELTO ${cheque}` }]);
      await page.goto(`/tesoreria/conciliacion/${statement.id}`);
      const line = page.locator(`[data-testid="line"][data-reference="${reference}"]`);
      await line.getByTestId('return-from-line').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: 'Registrar cheque devuelto' })).toBeVisible();
      // The account's posted cheque receipts of the line's amount; the only one is proposed.
      await expect(dialog).toContainText(cheque);
      await dialog.getByTestId('line-return-reason').getByRole('textbox').fill('El banco devolvió el cheque (e2e).');
      await dialog.getByTestId('save-line-return').click();

      await expect(
        page.getByText(
          new RegExp(
            `Se registró el cheque devuelto del cobro ${receipt.number} con la partida EG-\\d{4}-\\d{6} y se concilió con la línea\\.`
          )
        )
      ).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(line).toHaveCount(0);
      await page.getByTestId('tab-conciliadas').click();
      await expect(page.locator(`[data-testid="match-line"][data-reference="${reference}"]`)).toHaveCount(1);

      // The receipt is "Devuelto" with its return, and its sale owes again.
      await page.goto(`/ventas/cobros/${receipt.id}`);
      await expect(page.getByTestId('receipt-status')).toHaveText('Devuelto');
      await expect(page.getByTestId('receipt-returns').getByTestId('return-status')).toHaveText('Registrada');
      await page.goto(`/ventas/${sale.id}`);
      await expect(page.getByTestId('sale-balance')).toContainText(money(sale.total));
    } finally {
      // The statement first (its match removed), then the return, the receipt and the sale, as the finance manager.
      await resetStatements(browser);
      await voidReturns(finance, [receipt?.id ?? null]);
      await voidReceipts(finance, [receipt?.id ?? null]);
      await voidSales(finance, [sale?.id ?? null]);
    }
  });
});

test.describe("UC-SAL-012 Void a returned cheque's record", () => {
  test('TC-SAL-012-01 void on screen', async ({ page, browser }) => {
    const seller = await personPage(browser, USERS.sales);
    const treasury = await personPage(browser, USERS.treasury);
    let sale: SaleJson | null = null;
    let receipt: ReceiptJson | null = null;
    await signIn(page, USERS.finance);
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      sale = await creditSale(seller, customer.id, 4);
      // A receipt of part of the sale, so the balance it leaves is not 0.
      receipt = await recordReceipt(treasury, {
        customerId: customer.id,
        form: 'CHEQUE',
        reference: freshCheque(),
        applications: [{ saleId: sale.id, amount: 6_000 }]
      });
      await returnCheque(treasury, receipt.id);

      await page.goto(`/ventas/cobros/${receipt.id}`);
      await expect(page.getByTestId('receipt-status')).toHaveText('Devuelto');
      await page.getByTestId('void-return').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      // The sale the receipt pays again, with its balance after the void: what the receipt left.
      await expect(
        dialog.getByTestId('return-sales').locator(`tr[data-sale="${sale.number}"]`).getByTestId('return-balance-after')
      ).toHaveText(money(sale.total - 6_000));
      await dialog
        .getByTestId('return-reason')
        .getByRole('textbox')
        .fill('El banco reversó la devolución: el cheque sí tenía fondos (e2e).');
      await dialog.getByTestId('confirm-return').getByRole('button').click();

      await expect(
        page.getByText(`Se anuló la devolución del cobro ${receipt.number}; el cobro vuelve a aplicarse a sus facturas.`)
      ).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByTestId('receipt-status')).toHaveText('Contabilizado');
      const voided = page.getByTestId('receipt-returns').locator('tr[data-status="ANULADA"]');
      await expect(voided.getByTestId('return-status')).toHaveText('Anulada');
      await expect(voided.getByTestId('return-reversal')).toHaveText(/^RV-\d{4}-\d{6}$/);
      await expect(
        page.getByTestId('receipt-applications').locator(`tr[data-sale="${sale.number}"]`).getByTestId('line-balance')
      ).toHaveText(money(sale.total - 6_000));
      expect((await receiptOf(page, receipt.id)).status).toBe('CONTABILIZADO');
    } finally {
      await voidReturns(page, [receipt?.id ?? null]);
      await voidReceipts(page, [receipt?.id ?? null]);
      await voidSales(page, [sale?.id ?? null]);
    }
  });
});

test.describe("UC-SAL-068 Confirm a receipt's cheque", () => {
  test('TC-SAL-068-01 confirm and remove on screen', async ({ page, browser }) => {
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let receipt: ReceiptJson | null = null;
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      sale = await creditSale(seller, customer.id, 4);
      await signIn(page, USERS.treasury);
      const cheque = freshCheque();
      receipt = await recordReceipt(page, {
        customerId: customer.id,
        form: 'CHEQUE',
        reference: cheque,
        applications: [{ saleId: sale.id, amount: 6_000 }]
      });

      await page.goto(`/ventas/cobros/${receipt.id}`);
      const data = page.getByTestId('receipt-data');
      await expect(data).toContainText('Sin confirmar');
      await page.getByTestId('confirm-cheque').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('cheque-receipt')).toContainText(cheque);
      // The date proposed is today, the receipt's date too.
      await expect(dialog.getByTestId('funds-date').getByRole('textbox')).toHaveValue(shown(today()));
      await dialog.getByTestId('confirm-funds').getByRole('button').click();
      await expect(page.getByText(`Se confirmaron los fondos del cheque de ${receipt.number}.`)).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(data).toContainText(`Liberados el ${shown(today())}. Confirmó`);
      await expect(page.getByTestId('confirm-cheque')).toHaveCount(0);

      // The finance manager reads what was confirmed and has neither button.
      await finance.goto(`/ventas/cobros/${receipt.id}`);
      await expect(finance.getByTestId('receipt-data')).toContainText(`Liberados el ${shown(today())}`);
      await expect(finance.getByTestId('unconfirm-cheque')).toHaveCount(0);
      await expect(finance.getByTestId('confirm-cheque')).toHaveCount(0);

      await page.getByTestId('unconfirm-cheque').getByRole('button').click();
      await confirmDialog(page, 'Quitar confirmación');
      await expect(page.getByText(`Se quitó la confirmación del cheque de ${receipt.number}.`)).toBeVisible();
      await expect(data).toContainText('Sin confirmar');
    } finally {
      await voidReceipts(finance, [receipt?.id ?? null]);
      await voidSales(finance, [sale?.id ?? null]);
    }
  });

  test('TC-SAL-007-09 the cheques waiting for confirmation', async ({ page, browser }) => {
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let sale: SaleJson | null = null;
    let receipt: ReceiptJson | null = null;
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      sale = await creditSale(seller, customer.id, 4);
      await signIn(page, USERS.treasury);
      const cheque = freshCheque();
      receipt = await recordReceipt(page, {
        customerId: customer.id,
        form: 'CHEQUE',
        reference: cheque,
        applications: [{ saleId: sale.id, amount: 6_000 }]
      });

      await page.goto(`/ventas/cobros?q=${cheque}`);
      const rows = page.getByTestId('receipts').locator(`tbody tr[data-number="${receipt.number}"]`);
      await expect(rows).toHaveCount(1);
      await page.getByTestId('waiting-filter').getByRole('switch').click();
      await expect(page).toHaveURL(/porConfirmar=si/);
      await expect(rows).toHaveCount(1);

      await rows.getByTestId('receipt-link').click();
      await page.getByTestId('confirm-cheque').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('confirm-funds').getByRole('button').click();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByTestId('receipt-data')).toContainText('Liberados el');

      await page.goto(`/ventas/cobros?q=${cheque}&porConfirmar=si`);
      await expect(page.getByTestId('waiting-filter').getByRole('switch')).toBeChecked();
      await expect(page.getByTestId('receipts')).toHaveCount(0);
      await page.getByTestId('waiting-filter').getByRole('switch').click();
      await expect(rows).toHaveCount(1);
    } finally {
      await voidReceipts(finance, [receipt?.id ?? null]);
      await voidSales(finance, [sale?.id ?? null]);
    }
  });
});
