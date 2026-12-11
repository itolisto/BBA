import { expect, test } from '@playwright/test';
import { productByCode } from './support/inventory';
import { openMenuEntry } from './support/menu';
import { branchId, supplierId, todayGT } from './support/purchase-orders';
import { money } from './support/sales';
import { USERS, signIn } from './support/session';
import { STOCK_BRANCH_CODE, STOCK_PRODUCT_CODE, freshDte, recordInvoice, voidAll } from './support/supplier-invoices';
import { personPage } from './support/suppliers';

interface ReplenishmentJson {
  branch: { id: string; code: string };
  asOf: string;
  items: { product: { code: string }; suggested: number; low: boolean }[];
}

interface BySupplierJson {
  items: { supplier: { id: string; name: string }; invoiceCount: number; total: number }[];
  summary: { supplierCount: number; total: number };
}

// The purchase reports of slice 17-rest (UC-INV-037..039), read on the first demo company. The replenishment only reads: what it
// lists depends on the seeded stock and sales, so the spec compares the screen with the API's own answer. The history and the
// purchases by supplier read an invoice the accountant records today, voided in `finally` by the finance manager (the recorder
// cannot void, BR-APR-007).

test.describe('UC-INV-037 Replenishment of a branch', () => {
  test('TC-INV-037-01 the replenishment on screen', async ({ page }) => {
    await signIn(page, USERS.purchasing);
    await openMenuEntry(page, 'replenishment');
    await expect(page.getByRole('heading', { name: 'Reabastecimiento', level: 1 })).toBeVisible();
    await expect(page.getByTestId('replenishment-note')).toHaveText('Sugerencia de compra. No genera órdenes de compra.');

    // The branch in the URL: the first by code by default, the one picked afterwards.
    const branch = await branchId(page, STOCK_BRANCH_CODE);
    await page.goto(`/reportes/compras/reabastecimiento?sucursal=${branch}`);
    const answer = (await (await page.request.get(`/api/v1/replenishment?branchId=${branch}`)).json()) as ReplenishmentJson;
    if (answer.items.length === 0) {
      await expect(page.getByTestId('replenishment-empty')).toBeVisible();
    } else {
      const table = page.getByTestId('replenishment');
      await expect(table.locator('tbody tr')).toHaveCount(answer.items.length);
      // The rows in the API's order: suggested descending, then the code.
      await expect(table.locator('tbody tr').first()).toHaveAttribute('data-code', answer.items[0].product.code);
      const low = answer.items.filter((item) => item.low).length;
      await expect(table.getByTestId('row-low')).toHaveCount(low);
    }
    await expect(page).toHaveURL(new RegExp(`sucursal=${branch}`));

    // "Descargar CSV": the server's file name, the branch's code and today.
    const download = page.waitForEvent('download');
    await page.getByTestId('csv').getByRole('button').click();
    expect((await download).suggestedFilename()).toBe(`reabastecimiento-${STOCK_BRANCH_CODE}-${answer.asOf}.csv`);
  });
});

test.describe('UC-INV-038 Purchase history', () => {
  test('TC-INV-038-01 the history on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    try {
      const product = await productByCode(page, STOCK_PRODUCT_CODE);
      const invoice = await recordInvoice(page, {
        supplierId: await supplierId(page),
        dteType: 'FACT',
        dteSeries: 'HC',
        dteNumber: freshDte(),
        invoiceDate: todayGT(),
        branchId: await branchId(page, STOCK_BRANCH_CODE),
        vatCredit: true,
        lines: [{ kind: 'INVENTARIO', productId: product.id, quantity: 3_000, unitPrice: 11_200 }]
      });
      ids.push(invoice.id);

      await openMenuEntry(page, 'purchase-history');
      await expect(page.getByRole('heading', { name: 'Historial de compras', level: 1 })).toBeVisible();
      // The item's name in lower case finds the line (the search ignores case and accents) and goes to the URL.
      await page.getByTestId('history-search').getByRole('searchbox').fill(product.name.toLowerCase());
      await expect(page).toHaveURL(/q=/);
      const row = page.getByTestId('purchase-history').locator(`tr[data-number="${invoice.number}"]`);
      await expect(row).toBeVisible();
      await expect(row).toHaveAttribute('data-code', STOCK_PRODUCT_CODE);
      // Q112.00 a unit with IVA is Q100.00 without it (BR-INV-011).
      await expect(row.getByTestId('row-cost')).toHaveText(money(10_000));
      // "Cargar más" only when the search has more lines than a page.
      const more = page.getByTestId('load-more');
      if (await more.isVisible()) {
        const before = await page.getByTestId('purchase-history').locator('tbody tr').count();
        await more.getByRole('button').click();
        await expect(page.getByTestId('purchase-history').locator('tbody tr')).not.toHaveCount(before);
      }
      // The invoice's number opens it.
      await row.getByTestId('invoice-link').click();
      await expect(page).toHaveURL(new RegExp(`/compras/facturas/${invoice.id}$`));
    } finally {
      await voidAll(finance, ids);
    }
  });
});

test.describe('UC-INV-039 Purchases by supplier', () => {
  test('TC-INV-039-01 the report on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    try {
      const today = todayGT();
      const supplier = await supplierId(page);
      const product = await productByCode(page, STOCK_PRODUCT_CODE);
      const invoice = await recordInvoice(page, {
        supplierId: supplier,
        dteType: 'FACT',
        dteSeries: 'CP',
        dteNumber: freshDte(),
        invoiceDate: today,
        branchId: await branchId(page, STOCK_BRANCH_CODE),
        vatCredit: true,
        lines: [{ kind: 'INVENTARIO', productId: product.id, quantity: 1_000, unitPrice: 22_400 }]
      });
      ids.push(invoice.id);

      await openMenuEntry(page, 'purchases-by-supplier');
      await expect(page.getByRole('heading', { name: 'Compras por proveedor', level: 1 })).toBeVisible();
      // The range of today alone, in the URL.
      await page.goto(`/reportes/compras/por-proveedor?desde=${today}&hasta=${today}`);
      const answer = (await (
        await page.request.get(`/api/v1/reports/purchases-by-supplier?from=${today}&to=${today}&size=100`)
      ).json()) as BySupplierJson;
      const mine = answer.items.find((item) => item.supplier.id === supplier)!;
      expect(mine.invoiceCount).toBeGreaterThanOrEqual(1);
      const row = page.getByTestId('purchases-by-supplier').locator(`tr[data-supplier="${supplier}"]`);
      await expect(row.getByTestId('row-total')).toHaveText(money(mine.total));
      await expect(page.getByTestId('footer-total')).toHaveText(money(answer.summary.total));
      // "Buscar proveedor" narrows the rows on screen.
      await page.getByTestId('supplier-search').getByRole('searchbox').fill(mine.supplier.name.slice(0, 6));
      await expect(row).toBeVisible();

      // "Descargar CSV": the range as a file, named by the server.
      const download = page.waitForEvent('download');
      await page.getByTestId('csv').getByRole('button').click();
      expect((await download).suggestedFilename()).toBe(`compras-por-proveedor-${today}-${today}.csv`);
    } finally {
      await voidAll(finance, ids);
    }
  });
});
