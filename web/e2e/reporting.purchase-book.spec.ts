import { expect, test } from '@playwright/test';
import { accountByCode, today } from './support/api';
import { productByCode } from './support/inventory';
import { branchId, supplierId, todayGT } from './support/purchase-orders';
import { money } from './support/sales';
import { USERS, signIn } from './support/session';
import { EXPENSE_ACCOUNT, STOCK_BRANCH_CODE, STOCK_PRODUCT_CODE, freshDte, recordInvoice, voidAll } from './support/supplier-invoices';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

interface BookJson {
  items: {
    invoiceId: string;
    number: string;
    goodsBase: number;
    fixedAssetsBase: number;
    servicesBase: number;
    noCredit: number;
    vat: number;
    total: number;
  }[];
  summary: { documentCount: number; total: number };
  preliminary: boolean;
}

/** A cell that shows 0 as a dash, as the book does. */
const cell = (cents: number): string => (cents === 0 ? '—' : money(cents));

// Two invoices the accountant records this month (UC-REP-001): one with a goods line and an expense line that claims IVA credit,
// one expense without credit. Other specs' invoices of the month are voided by their own specs, so the book lists only live ones;
// still, the spec finds its rows by their internal number and reads the footer's count and total from the API's summary, never as
// fixed numbers. Both invoices are voided in `finally` by the finance manager (the recorder cannot void, BR-APR-007), newest first.

test.describe('UC-REP-001 Purchases book of a month', () => {
  test('TC-REP-001-01 book on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    try {
      const supplier = await supplierId(page);
      const branch = await branchId(page, STOCK_BRANCH_CODE);
      const product = await productByCode(page, STOCK_PRODUCT_CODE);
      const expense = await accountByCode(page, EXPENSE_ACCOUNT, 'EXPENSE');
      const withCredit = await recordInvoice(page, {
        supplierId: supplier,
        dteType: 'FACT',
        dteSeries: 'LC',
        dteNumber: freshDte(),
        invoiceDate: todayGT(),
        branchId: branch,
        vatCredit: true,
        lines: [
          { kind: 'INVENTARIO', productId: product.id, quantity: 2_000, unitPrice: 44_800 },
          { kind: 'GASTO', description: 'Papelería del libro de compras e2e', accountId: expense.id, quantity: 1_000, unitPrice: 112_000 }
        ]
      });
      ids.push(withCredit.id);
      const withoutCredit = await recordInvoice(page, {
        supplierId: supplier,
        dteType: 'FACT',
        dteSeries: 'LC',
        dteNumber: freshDte(),
        invoiceDate: todayGT(),
        branchId: branch,
        vatCredit: false,
        lines: [{ kind: 'GASTO', description: 'Gasto sin crédito fiscal e2e', accountId: expense.id, quantity: 1_000, unitPrice: 56_000 }]
      });
      ids.push(withoutCredit.id);

      const [year, month] = today().split('-').map(Number);
      const mm = String(month).padStart(2, '0');
      const book = (await (
        await page.request.get(`/api/v1/reports/purchase-book?year=${year}&month=${month}&size=200`)
      ).json()) as BookJson;
      const rowOf = (number: string) => book.items.find((item) => item.number === number)!;
      const credited = rowOf(withCredit.number);
      const uncredited = rowOf(withoutCredit.number);
      expect(credited.goodsBase).toBeGreaterThan(0);
      expect(credited.servicesBase).toBeGreaterThan(0);
      expect(uncredited.noCredit).toBe(withoutCredit.total);

      await openMenuEntry(page, 'purchase-book');
      await expect(page.getByRole('heading', { name: 'Libro de compras', level: 1 })).toBeVisible();
      await expect(page.getByTestId('preliminary')).toHaveText('Preliminar');
      const table = page.getByTestId('purchase-book');

      // The invoice with IVA credit: its goods and services bases, its IVA and its total; nothing in the two columns without credit.
      const first = table.locator(`tr[data-number="${withCredit.number}"]`);
      await expect(first.getByTestId('row-type')).toContainText('FACT');
      await expect(first.getByTestId('row-dte')).toHaveText(withCredit.dteNumber);
      await expect(first.getByTestId('row-goods')).toHaveText(cell(credited.goodsBase + credited.fixedAssetsBase));
      await expect(first.getByTestId('row-services')).toHaveText(cell(credited.servicesBase));
      await expect(first.getByTestId('row-vat')).toHaveText(cell(credited.vat));
      await expect(first.getByTestId('row-no-credit')).toHaveText('—');
      await expect(first.getByTestId('row-total')).toHaveText(money(withCredit.total));
      // The one without credit: its total under "No genera crédito", no base and no IVA (D4).
      const second = table.locator(`tr[data-number="${withoutCredit.number}"]`);
      await expect(second.getByTestId('row-no-credit')).toHaveText(money(withoutCredit.total));
      await expect(second.getByTestId('row-goods')).toHaveText('—');
      await expect(second.getByTestId('row-services')).toHaveText('—');
      await expect(second.getByTestId('row-vat')).toHaveText('—');
      await expect(second.getByTestId('row-total')).toHaveText(money(withoutCredit.total));
      // The footer: the month's count of documents and its totals (BR-REP-002).
      await expect(page.getByTestId('book-footer')).toContainText(`TOTALES · ${book.summary.documentCount} DOCUMENTOS`);
      await expect(page.getByTestId('footer-total')).toHaveText(money(book.summary.total));
      expect(book.preliminary).toBe(true);

      // The CSV is the same month, as a file (UC-REP-001 A1).
      const download = page.waitForEvent('download');
      await page.getByTestId('csv').getByRole('button').click();
      expect((await download).suggestedFilename()).toBe(`libro-de-compras-${year}-${mm}.csv`);

      // The print layout: the company, the book's heading and month, and "PRELIMINAR"; the actions are not on paper.
      await page.emulateMedia({ media: 'print' });
      const head = page.getByTestId('print-head');
      await expect(head).toContainText('Empresa Demo, S.A.');
      await expect(head).toContainText('REGISTRO DE COMPRAS · OPERACIÓN DEL MES');
      await expect(head).toContainText(`01/${mm}/${year} AL`);
      await expect(head).toContainText('PRELIMINAR');
      await expect(page.getByTestId('csv')).toBeHidden();
      await page.emulateMedia({ media: 'screen' });

      // A row's internal number opens the invoice (the accountant reads supplier invoices).
      await first.getByTestId('invoice-link').click();
      await expect(page).toHaveURL(new RegExp(`/compras/facturas/${withCredit.id}$`));
      await expect(page.getByRole('heading', { name: withCredit.number, level: 1 })).toBeVisible();
    } finally {
      await voidAll(finance, ids);
    }
  });
});
