import { expect, test } from '@playwright/test';
import { today } from './support/api';
import { openMenuEntry } from './support/menu';
import { confirmDialog, pick } from './support/purchase-orders';
import { cancelQuotes, createQuote, quoteOf } from './support/quotes';
import {
  BUSINESS_LINE,
  COST_CENTER,
  CREDIT_CUSTOMER,
  SALE_BRANCH,
  SALE_PRODUCT,
  SALE_SERVICE,
  customerByName,
  money,
  supervisorSigns,
  voidSales
} from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// The quotes are written in the first demo company by its seller (ventas@, VENTAS_AUX: sale.create) and cancelled in `finally`
// (UC-SAL-024): a quote is never deleted, it keeps its number. The conversion is covered by the api tests (TC-SAL-003-42..51);
// TC-SAL-021-02 checks that "Convertir a venta" opens the issue page with `?cotizacion=`, and TC-SAL-003-52 converts one at a price
// off the list with the supervisor (slice 12d), voiding its sale in `finally`.

/** A date [days] before today, ISO. */
function daysAgo(days: number): string {
  const date = new Date(`${today()}T00:00:00Z`);
  date.setUTCDate(date.getUTCDate() - days);
  return date.toISOString().slice(0, 10);
}

test.describe('UC-SAL-020 List quotes', () => {
  test('TC-SAL-020-03 the list on screen', async ({ page }) => {
    await signIn(page, USERS.sales);
    const ids: (string | null)[] = [];
    try {
      const open = await createQuote(page, { prospect: { name: 'Prospecto e2e abierta' }, lines: [{ code: SALE_PRODUCT, units: 1 }] });
      ids.push(open.id);
      // Dated 20 days ago with 15 days of validity: read as expired today (BR-SAL-030).
      const expired = await createQuote(page, {
        prospect: { name: 'Prospecto e2e vencida' },
        quoteDate: daysAgo(20),
        lines: [{ code: SALE_PRODUCT, units: 1 }]
      });
      ids.push(expired.id);
      expect(expired.status).toBe('VENCIDA');

      await openMenuEntry(page, 'quotes');
      await expect(page.getByRole('heading', { name: 'Cotizaciones', level: 1 })).toBeVisible();
      await page.getByTestId('quote-chips').getByRole('button', { name: 'Vencidas' }).click();
      await expect(page).toHaveURL(/estado=VENCIDA/);
      const table = page.getByTestId('quotes');
      await expect(table.locator(`tbody tr[data-number="${expired.number}"]`)).toHaveCount(1);
      await expect(table.locator(`tbody tr[data-number="${open.number}"]`)).toHaveCount(0);
      const row = table.locator(`tbody tr[data-number="${expired.number}"]`);
      await expect(row.getByTestId('quote-party')).toContainText('Prospecto e2e vencida');
      await expect(row.getByTestId('quote-total')).toHaveText(money(expired.total));
      await expect(row.getByTestId('quote-status')).toHaveText('Vencida');
    } finally {
      await cancelQuotes(page, ids);
    }
  });
});

test.describe('UC-SAL-021 See a quote', () => {
  test('TC-SAL-021-02 the page and its print', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    let id: string | null = null;
    try {
      const quote = await createQuote(page, {
        prospect: { name: 'Constructora e2e Peñón', nit: '4455667', contact: 'Ana, 5555-1234' },
        lines: [
          { code: SALE_PRODUCT, units: 2 },
          { code: SALE_SERVICE, units: 1, unitPrice: 60_000 }
        ]
      });
      id = quote.id;
      await page.goto(`/ventas/cotizaciones/${quote.id}`);
      await expect(page.getByTestId('quote-status')).toHaveText('Abierta');
      await expect(page.getByTestId('quote-party')).toContainText('Constructora e2e Peñón');
      await expect(page.getByTestId('quote-party')).toContainText('Ana, 5555-1234');
      await expect(page.getByTestId('quote-lines').locator('tbody tr')).toHaveCount(2);
      await expect(page.getByTestId('quote-total')).toHaveText(`Q ${money(quote.total)}`);
      await expect(page.getByTestId('quote-validity')).toContainText('15 días');
      for (const action of ['edit-quote', 'cancel-quote', 'convert-quote']) await expect(page.getByTestId(action)).toBeVisible();

      // The print layout: the printed heading names the quote; the rail and the actions are not printed.
      await page.emulateMedia({ media: 'print' });
      await expect(page.getByTestId('print-head')).toContainText(quote.number);
      await expect(page.getByTestId('edit-quote')).toBeHidden();
      await expect(page.getByRole('navigation').first()).toBeHidden();
      await page.emulateMedia({ media: 'screen' });

      // "Convertir a venta" opens the issue page with the quote.
      await page.getByTestId('convert-quote').click();
      await expect(page).toHaveURL(new RegExp(`/ventas/nueva\\?cotizacion=${quote.id}`));
      await expect(page.getByTestId('sale-from-quote')).toContainText(quote.number);

      // The auditor reads it (sale.read) without the actions.
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto(`/ventas/cotizaciones/${quote.id}`);
      await expect(auditor.getByTestId('quote-status')).toHaveText('Abierta');
      await expect(auditor.getByTestId('edit-quote')).toHaveCount(0);
      await expect(auditor.getByTestId('convert-quote')).toHaveCount(0);
    } finally {
      await cancelQuotes(page, [id]);
    }
  });
});

test.describe('UC-SAL-022 Create a quote', () => {
  test('TC-SAL-022-12 on screen', async ({ page }) => {
    await signIn(page, USERS.sales);
    let id: string | null = null;
    try {
      await page.goto('/ventas/cotizaciones');
      await page.getByTestId('new-quote').click();
      await expect(page.getByRole('heading', { name: 'Nueva cotización', level: 1 })).toBeVisible();
      await page.getByTestId('quote-party-kind').getByRole('radio', { name: 'Un prospecto' }).check();
      await page.getByTestId('quote-prospect-name').locator('input').fill('Prospecto e2e pantalla');
      await page.getByTestId('quote-prospect-contact').locator('input').fill('Luis, 5555-0000');
      await pick(page, page, 'Sucursal', SALE_BRANCH);
      const lines = page.getByTestId('form-lines');
      await pick(page, lines.locator('tr[data-line="1"]'), 'Producto', SALE_PRODUCT);
      await expect(lines.locator('tr[data-line="1"]').getByTestId('line-amount')).not.toHaveText('—');
      await page.getByTestId('add-line').click();
      await pick(page, lines.locator('tr[data-line="2"]'), 'Producto', SALE_SERVICE);
      await lines.locator('tr[data-line="2"]').getByTestId('line-price').locator('input').fill('600.00');
      await page.getByTestId('quote-discount').locator('input').fill('10.00');
      const total = (await page.getByTestId('form-total').textContent())?.trim();
      await page.getByTestId('save-quote').click();

      await expect(page).toHaveURL(/\/ventas\/cotizaciones\/[0-9a-f-]{36}$/);
      id = page.url().split('/').pop() ?? null;
      await expect(page.getByRole('heading', { level: 1 })).toContainText(/COT-\d{4}-\d{6}/);
      await expect(page.getByTestId('quote-total')).toHaveText(total ?? '');
      await expect(page.getByTestId('quote-discount')).toHaveText('Q 10.00');
    } finally {
      await cancelQuotes(page, [id]);
    }
  });
});

test.describe('UC-SAL-023 Change a quote', () => {
  test('TC-SAL-023-04 on screen', async ({ page }) => {
    await signIn(page, USERS.sales);
    let id: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      const quote = await createQuote(page, { customerId: customer.id, lines: [{ code: SALE_PRODUCT, units: 1 }] });
      id = quote.id;
      await page.goto(`/ventas/cotizaciones/${quote.id}`);
      await page.getByTestId('edit-quote').click();
      await expect(page).toHaveURL(new RegExp(`/ventas/cotizaciones/${quote.id}/editar$`));
      await expect(page.getByRole('heading', { level: 1 })).toContainText(quote.number);
      await page.getByTestId('add-line').click();
      const lines = page.getByTestId('form-lines');
      await pick(page, lines.locator('tr[data-line="2"]'), 'Producto', SALE_SERVICE);
      await lines.locator('tr[data-line="2"]').getByTestId('line-price').locator('input').fill('250.00');
      await page.getByTestId('save-quote').click();

      await expect(page).toHaveURL(new RegExp(`/ventas/cotizaciones/${quote.id}$`));
      await expect(page.getByTestId('quote-lines').locator('tbody tr')).toHaveCount(2);
      const now = await quoteOf(page, quote.id);
      expect(now.version).toBe(2);
      expect(now.total).toBe(quote.total + 25_000);
      await expect(page.getByTestId('quote-total')).toHaveText(`Q ${money(now.total)}`);
    } finally {
      await cancelQuotes(page, [id]);
    }
  });
});

test.describe('UC-SAL-024 Cancel a quote', () => {
  test('TC-SAL-024-03 on screen', async ({ page }) => {
    await signIn(page, USERS.sales);
    let id: string | null = null;
    try {
      const quote = await createQuote(page, { prospect: { name: 'Prospecto e2e anulada' }, lines: [{ code: SALE_PRODUCT, units: 1 }] });
      id = quote.id;
      await page.goto(`/ventas/cotizaciones/${quote.id}`);
      await page.getByTestId('cancel-quote').click();
      await confirmDialog(page, 'Anular', 'El cliente eligió otro proveedor.');
      await expect(page.getByTestId('quote-status')).toHaveText('Anulada');
      await expect(page.getByTestId('quote-cancelled')).toContainText('El cliente eligió otro proveedor.');
      await expect(page.getByTestId('edit-quote')).toHaveCount(0);
    } finally {
      await cancelQuotes(page, [id]);
    }
  });
});

test.describe('UC-SAL-003 Issue a sale invoice from a quote (A13, with slice 12d)', () => {
  test('TC-SAL-003-52 a converted line off the list asks the supervisor', async ({ page, browser }) => {
    // The one spec that converts a quote: the 15a list's decision 3 seen on the page. AB-010 has its own price Q38.00 at 0101
    // (seeds, slice 12d); the quote offers it at Q36.00. The supervisor is the commercial manager (`supervisorSigns`).
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let quoteId: string | null = null;
    let saleId: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      const quote = await createQuote(page, { customerId: customer.id, lines: [{ code: 'AB-010', units: 1, unitPrice: 3_600 }] });
      quoteId = quote.id;
      await page.goto(`/ventas/cotizaciones/${quote.id}`);
      await page.getByTestId('convert-quote').click();
      await expect(page.getByTestId('sale-from-quote')).toContainText(quote.number);
      await pick(page, page, 'Centro de costo', COST_CENTER.name);
      await pick(page, page, 'Línea de negocio', BUSINESS_LINE.name);
      const row = page.getByTestId('form-lines').locator('tr[data-line="1"]');
      // The quoted price, with the list price at the branch beside it (BR-SAL-023).
      await expect(row.getByTestId('line-price').locator('input')).toHaveValue('36.00');
      await expect(row.getByTestId('line-off-list')).toContainText('Q 38.00');

      const answer = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('issue-sale').getByRole('button').click();
      await expect(page.getByTestId('cosign-summary')).toContainText('Q 36.00');
      await supervisorSigns(page, 'Precio cotizado al cliente');
      await confirmDialog(page, 'Emitir factura');
      const created = await answer;
      expect(created.status()).toBe(201);
      const sale = (await created.json()) as { id: string; quote: { id: string } | null };
      saleId = sale.id;
      expect(sale.quote?.id).toBe(quote.id);
      await expect(page).toHaveURL(new RegExp(`/ventas/${sale.id}$`));
      await expect(page.getByTestId('sale-quote-link')).toHaveText(quote.number);
      await expect(page.getByTestId('price-authorization')).toContainText('Precio cotizado al cliente');
    } finally {
      // The sale's void frees the quote, which is then cancelled.
      await voidSales(finance, [saleId]);
      await cancelQuotes(page, [quoteId]);
    }
  });
});
