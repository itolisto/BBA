import { type Browser, type Page, expect, test } from '@playwright/test';
import { accountByCode, today } from './support/api';
import { CURRENT_YEAR, availabilityOf, ensureHintCell, overdrawingPrice, setBudgetable } from './support/budgets';
import { type AgingTotals, expectAgingChart } from './support/charts';
import { choose, productByCode, stockByBranch } from './support/inventory';
import { SUPPLIER, act, branchId, confirmDialog, finish, orderOf, pick, supplierId, todayGT } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import {
  EXPENSE_ACCOUNT,
  STOCK_BRANCH_CODE,
  STOCK_PRODUCT_CODE,
  createStockOrder,
  freshDte,
  invoiceOf,
  recordExpenseInvoice,
  recordInvoice,
  voidAll
} from './support/supplier-invoices';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

// The invoices are recorded in the first demo company by its accountant (contador@), from the seeded supplier "Distribuidora La
// Económica" (UTILIDADES, GENERAL_12, no ISR withholding, 30 credit days, limit Q25,000.00), and voided in `finally` by its finance
// manager (finanzas@): an invoice is never deleted, and a void gives the stock, the order and the supplier's balance back. Several
// invoices are voided newest first (support/supplier-invoices.ts, `voidAll`): a later purchase still recorded blocks an earlier
// one's void, a voided one no longer does (BR-INV-012). An order the specs bill is created by the purchasing
// assistant, reviewed and authorised by the reviewer and the logistics manager, and cancelled in `finally` once its invoices are voided.

/** Cents as the screens write them (`1,120.00`). */
const money = (cents: number): string =>
  `${Math.trunc(cents / 100).toLocaleString('en-US')}.${String(Math.abs(cents) % 100).padStart(2, '0')}`;

/** The supplier's open balance through UC-PAY-001, and its part not yet due today: its row of "Cuentas por pagar". */
async function openBalance(page: Page, supplier: string): Promise<{ total: number; current: number }> {
  const answer = await page.request.get(`/api/v1/supplier-invoices?supplierId=${supplier}&open=true&size=200`);
  const items = ((await answer.json()) as { items: { balance: number; dueDate: string }[] }).items;
  const sum = (list: typeof items) => list.reduce((total, item) => total + item.balance, 0);
  return { total: sum(items), current: sum(items.filter((item) => item.dueDate >= todayGT())) };
}

interface Team {
  readonly purchasing: Page;
  readonly reviewer: Page;
  readonly logistics: Page;
}

/**
 * An approved order of two lines (12 units of the stock product at its branch and a fumigation service), and the people who approved
 * it: Q6,900.00 is level 2, approved by the logistics manager in one step (R3, BR-PUR-001).
 */
async function approvedOrder(browser: Browser): Promise<{ team: Team; id: string; number: string }> {
  const team: Team = {
    purchasing: await personPage(browser, USERS.purchasing),
    reviewer: await personPage(browser, USERS.reviewer),
    logistics: await personPage(browser, USERS.logistics)
  };
  const order = await createStockOrder(team.purchasing);
  await act(team.purchasing, order.id, 'submit');
  await act(team.logistics, order.id, 'approve');
  return { team, ...order };
}

const status = (page: Page) => page.getByTestId('invoice-status');

/** The second active seeded supplier, which TC-REP-001-14 shows as a small taxpayer. */
const SMALL_SUPPLIER = 'Papelería y Suministros El Estudiante';

test.describe('UC-PAY-001 List supplier invoices', () => {
  test('TC-PAY-001-01 list on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(page);
      id = invoice.id;
      await openMenuEntry(page, 'supplier-invoices');
      await expect(page.getByRole('heading', { name: 'Facturas de proveedor', level: 1 })).toBeVisible();
      await page.getByTestId('invoice-search').getByRole('searchbox').fill(invoice.dteNumber);
      await expect(page).toHaveURL(new RegExp(`q=${invoice.dteNumber}`));
      const rows = page.getByTestId('invoices').locator('tbody tr');
      await expect(rows).toHaveCount(1);
      const row = rows.first();
      await expect(row).toHaveAttribute('data-number', invoice.number);
      await expect(row).toContainText(SUPPLIER);
      await expect(row.getByTestId('invoice-total')).toHaveText('1,120.00');
      await expect(row.getByTestId('invoice-status')).toHaveText('Contabilizada');
      await expect(row.getByTestId('entry-link')).toHaveText(invoice.entry.number);

      await row.getByTestId('invoice-link').click();
      await expect(page).toHaveURL(new RegExp(`/compras/facturas/${invoice.id}$`));
      await expect(page.getByRole('heading', { name: invoice.number, level: 1 })).toBeVisible();

      // The auditor reads the list (supplier_invoice.read) but may not record an invoice.
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto(`/compras/facturas?q=${invoice.dteNumber}`);
      await expect(auditor.getByRole('heading', { name: 'Facturas de proveedor', level: 1 })).toBeVisible();
      await expect(auditor.getByTestId('invoices').locator(`tbody tr[data-number="${invoice.number}"]`)).toHaveCount(1);
      await expect(auditor.getByTestId('new-invoice')).toHaveCount(0);
    } finally {
      await voidAll(finance, [id]);
    }
  });
});

test.describe('UC-PAY-002 See a supplier invoice', () => {
  test('TC-PAY-002-01 invoice page on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const { team, id: orderId, number: orderNumber } = await approvedOrder(browser);
    let id: string | null = null;
    try {
      const product = await productByCode(page, STOCK_PRODUCT_CODE);
      const invoice = await recordInvoice(page, {
        supplierId: await supplierId(page),
        dteType: 'FACT',
        dteSeries: 'B',
        dteNumber: freshDte(),
        invoiceDate: todayGT(),
        branchId: await branchId(page, STOCK_BRANCH_CODE),
        purchaseOrderId: orderId,
        vatCredit: true,
        lines: [{ kind: 'INVENTARIO', orderLineNo: 1, productId: product.id, quantity: 6_000, unitPrice: 45_000 }]
      });
      id = invoice.id;

      await page.goto(`/compras/facturas?q=${invoice.dteNumber}`);
      await page.getByTestId('invoices').getByTestId('invoice-link').click();
      await expect(page.getByRole('heading', { name: invoice.number, level: 1 })).toBeVisible();
      await expect(status(page)).toHaveText('Contabilizada');
      await expect(page.getByTestId('invoice-data')).toContainText(SUPPLIER);
      // UX-2: opened from the list with its search, "Volver" names that list and brings the search back; a reload keeps it.
      const back = page.getByTestId('page-back');
      await expect(back).toContainText('Volver a Facturas de proveedor');
      await page.reload();
      await expect(page.getByTestId('page-back')).toContainText('Volver a Facturas de proveedor');
      await page.getByTestId('page-back').click();
      await expect(page).toHaveURL(new RegExp(`/compras/facturas\\?q=${invoice.dteNumber}`));
      await page.getByTestId('invoices').getByTestId('invoice-link').click();
      await expect(page.getByRole('heading', { name: invoice.number, level: 1 })).toBeVisible();
      await expect(page.getByTestId('invoice-data')).toContainText(`B-${invoice.dteNumber}`);
      const line = page.getByTestId('invoice-lines').locator('tr[data-line="1"]');
      await expect(line).toContainText(STOCK_PRODUCT_CODE);
      // 6 at Q450.00 with IVA: base 2,700.00 / 1.12 = 2,410.71 and IVA 289.29 (BR-PAY-008).
      await expect(line.getByTestId('line-amount')).toHaveText('2,700.00');
      await expect(line.getByTestId('line-base')).toHaveText('2,410.71');
      await expect(line.getByTestId('line-vat')).toHaveText('289.29');
      await expect(page.getByTestId('invoice-total')).toHaveText('Q 2,700.00');
      await expect(page.getByTestId('invoice-base')).toHaveText('Q 2,410.71');
      await expect(page.getByTestId('invoice-vat')).toHaveText('Q 289.29');
      await expect(page.getByTestId('invoice-balance')).toHaveText('Q 2,700.00');
      await expect(page.getByTestId('due-date')).toHaveText(/\d{2}\/\d{2}\/\d{4}/);
      await expect(page.getByTestId('entry-link')).toHaveText(invoice.entry.number);
      await expect(page.getByTestId('order-link')).toHaveText(orderNumber);
      // The accountant records invoices but does not void them (segregation by profile, UC-PAY-004).
      await expect(page.getByTestId('void-invoice')).toHaveCount(0);

      await finance.goto(`/compras/facturas/${invoice.id}`);
      await expect(finance.getByTestId('void-invoice')).toBeVisible();
    } finally {
      await voidAll(finance, [id]);
      await finish(team, orderId);
    }
  });
});

test.describe('UC-PAY-003 Record a supplier invoice', () => {
  test('TC-PAY-003-01 record a direct invoice with an expense line on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const dte = freshDte();
      await openMenuEntry(page, 'supplier-invoices');
      await page.getByTestId('new-invoice').click();
      await expect(page).toHaveURL(/\/compras\/facturas\/nueva$/);
      await expect(page.getByTestId('form-lines')).toBeVisible();
      await pick(page, page, 'Proveedor', SUPPLIER);
      await expect(page.getByTestId('invoice-supplier')).toContainText('45871236');
      await page.getByTestId('dte-series').getByRole('textbox').fill('A');
      await page.getByTestId('dte-number').getByRole('textbox').fill(dte);
      await pick(page, page, 'Sucursal', 'ASTRA Zona 12');

      const line = page.getByTestId('form-lines').locator('tr[data-line="1"]');
      await choose(page, line.getByTestId('line-kind'), 'Gasto o servicio');
      await line.getByTestId('line-description').getByRole('textbox').fill('Papelería de oficina');
      await pick(page, line, 'Cuenta', EXPENSE_ACCOUNT);
      await line.getByTestId('line-quantity').getByRole('textbox').fill('1');
      await line.getByTestId('line-price').getByRole('textbox').fill('1120.00');
      await expect(line.getByTestId('line-base')).toHaveText('1,000.00');
      await expect(line.getByTestId('line-vat')).toHaveText('120.00');
      await expect(page.getByTestId('form-total')).toHaveText('Q 1,120.00');

      // The preview shows the expense, the IVA and the payables lines before posting (BR-PAY-012).
      const preview = page.getByTestId('entry-preview').locator('tbody tr');
      await expect(preview).toHaveCount(3);
      await expect(preview.nth(0)).toContainText(EXPENSE_ACCOUNT);
      await expect(preview.nth(0)).toContainText('1,000.00');
      await expect(preview.nth(1)).toContainText('112020101');
      await expect(preview.nth(1)).toContainText('120.00');
      await expect(preview.nth(2)).toContainText('211010101');
      await expect(preview.nth(2)).toContainText('1,120.00');

      await page.getByTestId('post-invoice').click();
      await confirmDialog(page, 'Contabilizar');
      await expect(page.getByText(/Se contabilizó la factura CMP-\d{4}-\d{6} con la partida CO-\d{4}-\d{6}\./)).toBeVisible();
      await expect(page).toHaveURL(/\/compras\/facturas\/[0-9a-f-]{36}$/);
      id = page.url().split('/').pop()!;
      await expect(status(page)).toHaveText('Contabilizada');
      await expect(page.getByTestId('invoice-base')).toHaveText('Q 1,000.00');
      await expect(page.getByTestId('invoice-vat')).toHaveText('Q 120.00');
      await expect(page.getByTestId('invoice-total')).toHaveText('Q 1,120.00');

      // The supplier's row of "Cuentas por pagar" carries the invoice (the accountant holds payment.read).
      const supplier = await supplierId(page);
      const expected = await openBalance(page, supplier);
      expect(expected.current).toBeGreaterThanOrEqual(112_000);
      await page.goto('/compras/cuentas-por-pagar');
      const row = page.getByTestId('payables').locator('tbody tr').filter({ hasText: SUPPLIER });
      await expect(row.getByTestId('row-total')).toHaveText(money(expected.total));
    } finally {
      await voidAll(finance, [id]);
    }
  });

  test('TC-PAY-003-02 bill part of an order, then the rest, on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    // Line 1 is the goods (12) and line 2 the service (1): both invoices bring stock in, and voiding the second first lets the
    // first be voided after it (BR-INV-012).
    const { team, id: orderId, number: orderNumber } = await approvedOrder(browser);
    const ids: string[] = [];
    try {
      // From the order's page: half of line 1, without line 2.
      await page.goto(`/compras/ordenes/${orderId}`);
      await page.getByTestId('record-invoice').click();
      await expect(page).toHaveURL(new RegExp(`/compras/facturas/nueva\\?.*oc=${orderId}`));
      const lines = page.getByTestId('form-lines').locator('tbody tr');
      await expect(lines).toHaveCount(2);
      await expect(lines.nth(0).getByTestId('line-pending')).toContainText('pendiente 12');
      await expect(lines.nth(1).getByTestId('line-pending')).toContainText('pendiente 1');
      await expect(page.getByTestId('add-line').getByRole('button')).toBeDisabled();
      await lines.nth(1).getByTestId('remove-line').click();
      await expect(lines).toHaveCount(1);
      await lines.nth(0).getByTestId('line-quantity').getByRole('textbox').fill('6');
      await page.getByTestId('dte-series').getByRole('textbox').fill('C');
      await page.getByTestId('dte-number').getByRole('textbox').fill(freshDte());
      await page.getByTestId('post-invoice').click();
      await confirmDialog(page, 'Contabilizar');
      await expect(page).toHaveURL(/\/compras\/facturas\/[0-9a-f-]{36}$/);
      ids.push(page.url().split('/').pop()!);
      const first = await invoiceOf(page, ids[0]);

      await page.goto(`/compras/ordenes/${orderId}`);
      await expect(page.getByTestId('order-status')).toHaveText('Facturada parcialmente');
      await expect(page.getByTestId('order-invoices').locator('tbody tr')).toHaveCount(1);
      await expect(page.getByTestId('order-invoices')).toContainText(first.number);
      await expect(page.getByTestId('order-lines').locator('tr[data-line="1"]').getByTestId('line-invoiced')).toHaveText('6');
      await expect(page.getByTestId('order-lines').locator('tr[data-line="2"]').getByTestId('line-invoiced')).toHaveText('0');

      // From "Facturar una OC": the rest of both lines, which come with their pending quantities only.
      await page.goto('/compras/facturas/nueva');
      await pick(page, page, 'Proveedor', SUPPLIER);
      await pick(page, page, 'Facturar una OC', orderNumber);
      await expect(lines).toHaveCount(2);
      await expect(lines.nth(0).getByTestId('line-quantity').getByRole('textbox')).toHaveValue('6');
      await expect(lines.nth(1).getByTestId('line-quantity').getByRole('textbox')).toHaveValue('1');
      await pick(page, lines.nth(1), 'Cuenta', EXPENSE_ACCOUNT);
      await page.getByTestId('dte-series').getByRole('textbox').fill('C');
      await page.getByTestId('dte-number').getByRole('textbox').fill(freshDte());
      await page.getByTestId('post-invoice').click();
      await confirmDialog(page, 'Contabilizar');
      await expect(page).toHaveURL(/\/compras\/facturas\/[0-9a-f-]{36}$/);
      ids.push(page.url().split('/').pop()!);

      await page.goto(`/compras/ordenes/${orderId}`);
      await expect(page.getByTestId('order-status')).toHaveText('Facturada');
      await expect(page.getByTestId('order-invoices').locator('tbody tr')).toHaveCount(2);
      await expect(page.getByTestId('order-lines').locator('tr[data-line="1"]').getByTestId('line-invoiced')).toHaveText('12');
      await expect(page.getByTestId('order-lines').locator('tr[data-line="2"]').getByTestId('line-invoiced')).toHaveText('1');
      await expect(page.getByTestId('record-invoice')).toHaveCount(0);
    } finally {
      await voidAll(finance, ids);
      // With its invoices voided the order is approved again, and the reviewer cancels it.
      expect((await orderOf(team.reviewer, orderId)).status).toBe('APROBADA');
      await finish(team, orderId);
    }
  });

  // Slice 17-rest stage 5 (BR-TAX-030): a fuel purchase's IDP typed on the form, outside the lines and the IVA base, posted to the
  // role FUEL_IDP (seed 070: the provisional 612010161, a-66), shown on the invoice's page and in its own column of the purchases book.
  test('TC-PAY-003-54 an invoice with IDP on screen, and its column in the purchases book', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      await page.goto('/compras/facturas/nueva');
      await expect(page.getByTestId('form-lines')).toBeVisible();
      await pick(page, page, 'Proveedor', SUPPLIER);
      await page.getByTestId('dte-series').getByRole('textbox').fill('A');
      await page.getByTestId('dte-number').getByRole('textbox').fill(freshDte());
      await pick(page, page, 'Sucursal', 'ASTRA Zona 12');
      const line = page.getByTestId('form-lines').locator('tr[data-line="1"]');
      await choose(page, line.getByTestId('line-kind'), 'Gasto o servicio');
      await line.getByTestId('line-description').getByRole('textbox').fill('Diésel para la planta');
      await pick(page, line, 'Cuenta', EXPENSE_ACCOUNT);
      await line.getByTestId('line-quantity').getByRole('textbox').fill('1');
      await line.getByTestId('line-price').getByRole('textbox').fill('1120.00');
      await page.getByTestId('invoice-idp').getByRole('textbox').fill('47.00');

      // The lines keep their total; the IDP is a row of its own and the invoice's total carries it.
      await expect(page.getByTestId('form-total')).toHaveText('Q 1,120.00');
      await expect(page.getByTestId('form-base')).toHaveText('Q 1,000.00');
      await expect(page.getByTestId('form-idp')).toHaveText('Q 47.00');
      await expect(page.getByTestId('form-invoice-total')).toHaveText('Q 1,167.00');
      const preview = page.getByTestId('entry-preview').locator('tbody tr');
      await expect(preview).toHaveCount(4);
      await expect(preview.nth(1)).toContainText('612010161');
      await expect(preview.nth(1)).toContainText('47.00');
      await expect(preview.nth(3)).toContainText('211010101');
      await expect(preview.nth(3)).toContainText('1,167.00');

      await page.getByTestId('post-invoice').click();
      await confirmDialog(page, 'Contabilizar');
      await expect(page).toHaveURL(/\/compras\/facturas\/[0-9a-f-]{36}$/);
      id = page.url().split('/').pop()!;
      await expect(status(page)).toHaveText('Contabilizada');
      await expect(page.getByTestId('invoice-total')).toHaveText('Q 1,120.00');
      await expect(page.getByTestId('invoice-idp')).toHaveText('Q 47.00');
      await expect(page.getByTestId('invoice-total-idp')).toHaveText('Q 1,167.00');
      const { number } = await invoiceOf(page, id);

      // The purchases book of this month (its default) shows the IDP in its own column, outside the base and the IVA.
      await page.goto('/reportes/libro-de-compras');
      await expect(page.locator(`tr[data-number="${number}"]`).getByTestId('row-idp')).toHaveText('47.00');
      await expect(page.getByTestId('summary-idp')).toBeVisible();
    } finally {
      await voidAll(finance, [id]);
    }
  });
});

test.describe("UC-REP-001 Purchase book: the invoice form's DTE type (slice 11a-1)", () => {
  test("TC-REP-001-14 the form's type", async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    // The seeds hold no supplier of the PEQUENO regime: the list the form reads marks the second active one, "Papelería y Suministros
    // El Estudiante", as one (a state the seeds lack; nothing is recorded with it). Every other answer is the API's own.
    await page.route('**/api/v1/suppliers?*', async (route) => {
      const answer = await route.fetch();
      const body = (await answer.json()) as { items: { legalName: string; vatRegime: string }[] };
      for (const item of body.items) if (item.legalName === SMALL_SUPPLIER) item.vatRegime = 'PEQUENO';
      await route.fulfill({ response: answer, json: body });
    });
    const dteType = page.getByTestId('dte-type').getByRole('combobox');
    const vat = page.getByTestId('vat-credit').getByRole('switch');
    let id: string | null = null;
    try {
      await page.goto('/compras/facturas/nueva');
      await expect(page.getByTestId('form-lines')).toBeVisible();
      await pick(page, page, 'Proveedor', SMALL_SUPPLIER);
      await expect(dteType).toHaveText('Factura pequeño contribuyente');
      await expect(vat).not.toBeChecked();
      await expect(vat).toBeDisabled();

      await pick(page, page, 'Proveedor', SUPPLIER);
      await expect(dteType).toHaveText('Factura');
      await expect(vat).toBeChecked();
      await expect(vat).toBeEnabled();
      // A small taxpayer's DTE gives no IVA credit, whatever the supplier's regime (BR-PAY-008).
      await choose(page, page.getByTestId('dte-type'), 'Factura pequeño contribuyente');
      await expect(vat).not.toBeChecked();
      await expect(vat).toBeDisabled();
      await expect(page.getByTestId('vat-credit')).toContainText('pequeño contribuyente (FPEQ) no da crédito fiscal');

      await page.getByTestId('dte-series').getByRole('textbox').fill('P');
      await page.getByTestId('dte-number').getByRole('textbox').fill(freshDte());
      await pick(page, page, 'Sucursal', 'ASTRA Zona 12');
      const line = page.getByTestId('form-lines').locator('tr[data-line="1"]');
      await choose(page, line.getByTestId('line-kind'), 'Gasto o servicio');
      await line.getByTestId('line-description').getByRole('textbox').fill('Papelería de pequeño contribuyente');
      await pick(page, line, 'Cuenta', EXPENSE_ACCOUNT);
      await line.getByTestId('line-price').getByRole('textbox').fill('300.00');
      await expect(line.getByTestId('line-vat')).toHaveText('0.00');
      await page.getByTestId('post-invoice').click();
      await confirmDialog(page, 'Contabilizar');
      await expect(page).toHaveURL(/\/compras\/facturas\/[0-9a-f-]{36}$/);
      id = page.url().split('/').pop()!;
      await expect(page.getByTestId('invoice-data')).toContainText('Factura pequeño contribuyente (FPEQ)');
      await expect(page.getByTestId('invoice-data')).toContainText(`${SUPPLIER} · NIT 45871236`);
      await expect(page.getByTestId('dte-type-inferred')).toHaveCount(0);
      await expect(page.getByTestId('invoice-vat')).toHaveText('Q 0.00');
    } finally {
      await voidAll(finance, [id]);
    }
  });
});

test.describe('UC-PAY-004 Void a supplier invoice', () => {
  test('TC-PAY-004-01 void on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const { team, id: orderId } = await approvedOrder(browser);
    let id: string | null = null;
    try {
      const product = await productByCode(page, STOCK_PRODUCT_CODE);
      const expense = await accountByCode(page, EXPENSE_ACCOUNT, 'EXPENSE');
      const before = (await stockByBranch(page, STOCK_PRODUCT_CODE))[STOCK_BRANCH_CODE];
      const invoice = await recordInvoice(page, {
        supplierId: await supplierId(page),
        dteType: 'FACT',
        dteSeries: 'D',
        dteNumber: freshDte(),
        invoiceDate: todayGT(),
        branchId: await branchId(page, STOCK_BRANCH_CODE),
        purchaseOrderId: orderId,
        vatCredit: true,
        lines: [
          { kind: 'INVENTARIO', orderLineNo: 1, productId: product.id, quantity: 12_000, unitPrice: 45_000 },
          {
            kind: 'GASTO',
            orderLineNo: 2,
            description: 'Servicio de fumigación de bodega',
            accountId: expense.id,
            quantity: 1_000,
            unitPrice: 150_000
          }
        ]
      });
      id = invoice.id;
      expect((await orderOf(page, orderId)).status).toBe('FACTURADA');
      expect((await stockByBranch(page, STOCK_PRODUCT_CODE))[STOCK_BRANCH_CODE]).toBe(before + 12_000);

      // The accountant sees no "Anular factura".
      await page.goto(`/compras/facturas/${invoice.id}`);
      await expect(status(page)).toHaveText('Contabilizada');
      await expect(page.getByTestId('void-invoice')).toHaveCount(0);

      await finance.goto(`/compras/facturas/${invoice.id}`);
      await finance.getByTestId('void-invoice').click();
      await expect(finance.getByRole('dialog')).toContainText(invoice.entry.number);
      await confirmDialog(finance, 'Anular factura', 'Se registró con la serie equivocada.');
      await expect(finance.getByText('Se anuló la factura.')).toBeVisible();
      await expect(status(finance)).toHaveText('Anulada');
      await expect(finance.getByTestId('voided-note')).toContainText('Se registró con la serie equivocada.');
      await expect(finance.getByTestId('reversal-link')).toHaveText(/RV-\d{4}-\d{6}/);
      await expect(finance.getByTestId('invoice-balance')).toHaveText('Q 0.00');
      await expect(finance.getByTestId('void-invoice')).toHaveCount(0);

      await finance.goto(`/compras/ordenes/${orderId}`);
      await expect(finance.getByTestId('order-status')).toHaveText('Aprobada');
      expect((await stockByBranch(page, STOCK_PRODUCT_CODE))[STOCK_BRANCH_CODE]).toBe(before);
    } finally {
      await voidAll(finance, [id]);
      await finish(team, orderId);
    }
  });
});

test.describe('UC-PAY-005 See the payables aged by supplier', () => {
  test('TC-PAY-005-01 payables on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(page);
      id = invoice.id;
      const supplier = await supplierId(page);
      const expected = await openBalance(page, supplier);

      const treasury = await personPage(browser, USERS.treasury);
      await openMenuEntry(treasury, 'payables');
      await expect(treasury.getByRole('heading', { name: 'Saldos por pagar', level: 1 })).toBeVisible();
      await expect(treasury.getByTestId('tile-total')).toBeVisible();
      await expect(treasury.getByTestId('tile-total')).toContainText('vencido');
      await expect(treasury.getByTestId('totals-row')).toBeVisible();
      const row = treasury.getByTestId('payables').locator('tbody tr').filter({ hasText: SUPPLIER });
      await expect(row.getByTestId('row-total')).toHaveText(money(expected.total));
      // Invoiced today with 30 credit days: the invoice is under "Corriente".
      expect(expected.current).toBeGreaterThanOrEqual(invoice.total);
      await expect(row.locator('td[data-bucket="current"]')).toHaveText(money(expected.current));

      await row.getByTestId('supplier-link').click();
      await expect(treasury).toHaveURL(new RegExp(`/compras/facturas\\?.*proveedor=${supplier}`));
      await expect(treasury).toHaveURL(/saldo=si/);
      await expect(treasury.getByTestId('invoices').locator(`tbody tr[data-number="${invoice.number}"]`)).toHaveCount(1);
    } finally {
      await voidAll(finance, [id]);
    }
  });
  test('TC-PAY-005-07 print', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const invoice = await recordExpenseInvoice(page);
      id = invoice.id;
      const treasury = await personPage(browser, USERS.treasury);
      // Counts the calls to the browser's print dialog instead of opening it (a headless browser has none to show).
      await treasury.addInitScript(() => {
        (window as unknown as { printed: number }).printed = 0;
        window.print = () => {
          (window as unknown as { printed: number }).printed++;
        };
      });
      await treasury.goto('/compras/cuentas-por-pagar');
      await expect(treasury.getByTestId('payables').locator('tbody tr').filter({ hasText: SUPPLIER })).toHaveCount(1);
      await treasury.getByTestId('print').getByRole('button').click();
      await expect.poll(() => treasury.evaluate(() => (window as unknown as { printed: number }).printed)).toBe(1);
      await treasury.emulateMedia({ media: 'print' });
      await expect(treasury.getByTestId('print-head')).toContainText('Empresa Demo, S.A.');
      await expect(treasury.getByTestId('print-head')).toContainText('Saldos por pagar');
      await expect(treasury.getByTestId('print-head')).toContainText(`Al ${todayGT().split('-').reverse().join('/')}`);
      await expect(treasury.getByTestId('totals-row')).toBeVisible();
      await expect(treasury.getByTestId('print')).toBeHidden();
      await expect(treasury.getByTestId('as-of')).toBeHidden();
    } finally {
      await voidAll(finance, [id]);
    }
  });
  test('TC-PAY-005-08 the chart of the buckets', async ({ page, browser }) => {
    // The accountant records an invoice today from the usual supplier and one dated 75 days ago from the second seeded supplier
    // (30 credit days, so 45 days overdue: "31–60 días"); the finance manager voids both in `finally`, newest first.
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const ids: (string | null)[] = [];
    try {
      const account = await accountByCode(page, EXPENSE_ACCOUNT, 'EXPENSE');
      const second = (
        (await (await page.request.get(`/api/v1/suppliers?q=${encodeURIComponent(SMALL_SUPPLIER)}&size=200`)).json()) as {
          items: { id: string; legalName: string }[];
        }
      ).items.find((item) => item.legalName === SMALL_SUPPLIER)!;
      const [year, month, day] = todayGT().split('-').map(Number);
      const overdue = new Date(Date.UTC(year, month - 1, day - 75)).toISOString().slice(0, 10);
      ids.push(
        (
          await recordInvoice(page, {
            supplierId: second.id,
            dteType: 'FACT',
            dteSeries: 'A',
            dteNumber: freshDte(),
            invoiceDate: overdue,
            branchId: await branchId(page),
            vatCredit: true,
            lines: [{ kind: 'GASTO', description: 'Papelería atrasada e2e', accountId: account.id, quantity: 1_000, unitPrice: 56_000 }]
          })
        ).id
      );
      ids.push((await recordExpenseInvoice(page)).id);

      const treasury = await personPage(browser, USERS.treasury);
      const totalsOf = async (query: string): Promise<AgingTotals> =>
        ((await (await treasury.request.get(`/api/v1/payables${query}`)).json()) as { totals: AgingTotals }).totals;
      const totals = await totalsOf('');
      expect(totals.due31To60).toBeGreaterThanOrEqual(56_000);
      // `totals` are every row's, not the page's.
      expect(await totalsOf('?size=1')).toEqual(totals);

      await treasury.goto('/compras/cuentas-por-pagar');
      await expect(treasury.getByTestId('aging-chart').getByRole('heading', { name: 'Antigüedad', exact: true })).toBeVisible();
      await expectAgingChart(treasury, totals, { bucketTiles: false });

      // Filtered by one supplier (A2): the chart is that supplier's, and its title names it.
      await treasury.goto(`/compras/cuentas-por-pagar?proveedor=${second.id}`);
      await expect(treasury.getByTestId('aging-chart').getByRole('heading', { name: `Antigüedad de ${SMALL_SUPPLIER}` })).toBeVisible();
      await expectAgingChart(treasury, await totalsOf(`?supplierId=${second.id}`), { bucketTiles: false });
      await treasury.context().close();
    } finally {
      await voidAll(finance, ids);
    }
  });
});

test.describe('V270 T-BUD B3 The budget hint on a supplier invoice', () => {
  // Several people sign in and the cell is read through the API besides the screen: more than the default 30 s.
  test.setTimeout(90_000);
  test.beforeAll(async ({ browser }) => {
    await setBudgetable(browser, true);
    await ensureHintCell(browser, CURRENT_YEAR);
  });
  test.afterAll(async ({ browser }) => {
    await setBudgetable(browser, false);
  });

  test('TC-PAY-003-100 an expense line that overdraws its cell shows the warning, posts all the same and names its cell', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const now = await availabilityOf(page, CURRENT_YEAR, Number(today().slice(5, 7)));
      expect(now.accountBudgeted).toBe(true);
      await page.goto('/compras/facturas/nueva');
      await pick(page, page, 'Proveedor', SUPPLIER);
      await page.getByTestId('dte-series').getByRole('textbox').fill('A');
      await page.getByTestId('dte-number').getByRole('textbox').fill(freshDte());
      await pick(page, page, 'Sucursal', 'ASTRA Zona 12');
      const line = page.getByTestId('form-lines').locator('tr[data-line="1"]');
      await choose(page, line.getByTestId('line-kind'), 'Gasto o servicio');
      await line.getByTestId('line-description').getByRole('textbox').fill('Papelería que sobregira e2e');
      await pick(page, line, 'Cuenta', EXPENSE_ACCOUNT);
      await line.getByTestId('line-quantity').getByRole('textbox').fill('1');
      await line
        .getByTestId('line-price')
        .getByRole('textbox')
        .fill(String(overdrawingPrice(now.available)));
      await line.getByTestId('line-price').getByRole('textbox').blur();

      const hint = line.getByTestId('budget-hint');
      await expect(hint).toHaveAttribute('data-warning', 'OVERDRAWN');
      await expect(hint.getByTestId('budget-warning')).toContainText('Superaría el disponible del presupuesto');
      await expect(hint.getByTestId('budget-available')).toBeVisible();

      // BR-REP-034: the warning refuses nothing.
      await page.getByTestId('post-invoice').click();
      await confirmDialog(page, 'Contabilizar');
      await expect(page.getByText(/Se contabilizó la factura CMP-\d{4}-\d{6} con la partida CO-\d{4}-\d{6}\./)).toBeVisible();
      id = page.url().split('/').pop()!;
      await expect(status(page)).toHaveText('Contabilizada');
      // The posted invoice names the cell its line counted against (BR-PUR-027), and shows no hint any more.
      await expect(page.getByTestId('invoice-lines').locator('tr[data-line="1"]').getByTestId('line-cell')).toContainText(EXPENSE_ACCOUNT);
      await expect(page.getByTestId('budget-hint')).toHaveCount(0);
    } finally {
      await voidAll(finance, [id]);
    }
  });
});
