import { type Page, expect, test } from '@playwright/test';
import { closeOpenSessions, counterSale, openSession } from './support/cash';
import { branchId, stockByBranch } from './support/inventory';
import { confirmDialog, pick } from './support/purchase-orders';
import {
  BUSINESS_LINE,
  COST_CENTER,
  CREDIT_CUSTOMER,
  SALE_BRANCH,
  SALE_PRODUCT,
  SALE_SERVICE,
  type SaleJson,
  customerByName,
  coSignDiscount,
  ensureCashSession,
  finalConsumerId,
  issueSale,
  money,
  saleOf,
  supervisorSigns,
  voidGoodsSale,
  voidSales
} from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

// The sales are issued in the first demo company by its seller (ventas@, VENTAS_AUX) or its accountant (contador@), and voided in
// `finally` by its finance manager (finanzas@, FIN_GER): a sale is never deleted, and its void cancels the DTE, reverses its
// entries and gives the stock and the customer's balance back (support/sales.ts). The e2e stack runs the simulated certifier, which
// certifies by default; its other modes (reject, unreachable, timeout) have no HTTP control, so the pending, rejected and
// void-pending paths are covered by the api tests only (UseCase-SAL.md, TC-SAL-003-16/17/19, TC-SAL-004-05/06).

const status = (page: Page) => page.getByTestId('sale-status');
// UC-SAL-004 E23: the choices of "¿Qué pasó con la mercadería?".
const RECEIVED = 'Bodega recibió las unidades';
const NEVER_LEFT = 'La mercadería nunca salió';
const WITH_CUSTOMER = 'Quedan unidades con el cliente';

/** Fills the header of "Nueva factura" for a credit sale to the seeded credit customer, at 0101 with the required dimensions. */
async function creditHeader(page: Page): Promise<void> {
  await pick(page, page, 'Cliente', CREDIT_CUSTOMER);
  await expect(page.getByTestId('sale-condition')).toContainText('Crédito');
  await pick(page, page, 'Sucursal', SALE_BRANCH);
  await pick(page, page, 'Centro de costo', COST_CENTER.name);
  await pick(page, page, 'Línea de negocio', BUSINESS_LINE.name);
}

/** Fills line [n] (1-based) with a product and a quantity; the tier price is proposed. */
async function fillLine(page: Page, n: number, code: string, units: string): Promise<void> {
  const row = page.getByTestId('form-lines').locator(`tr[data-line="${n}"]`);
  await pick(page, row, 'Producto', code);
  await row.getByTestId('line-quantity').locator('input').fill(units);
  await expect(row.getByTestId('line-amount')).not.toHaveText('—');
}

test.describe('UC-SAL-001 List sales', () => {
  test('TC-SAL-001-01 list on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const sale = await issueSale(page, {
        customerId: await finalConsumerId(page),
        condition: 'CONTADO',
        lines: [{ code: SALE_PRODUCT, units: 1 }]
      });
      id = sale.id;
      expect(sale.felStatus).toBe('CERTIFICADO');

      await openMenuEntry(page, 'sale-invoices');
      await expect(page.getByRole('heading', { name: 'Facturas de venta', level: 1 })).toBeVisible();
      await page.getByTestId('sale-search').getByRole('searchbox').fill(sale.number);
      await expect(page).toHaveURL(new RegExp(`q=${sale.number}`));
      const rows = page.getByTestId('sales').locator('tbody tr');
      await expect(rows).toHaveCount(1);
      const row = rows.first();
      await expect(row).toHaveAttribute('data-number', sale.number);
      await expect(row.getByTestId('sale-receiver')).toContainText('Consumidor Final');
      await expect(row.getByTestId('sale-total')).toHaveText(money(sale.total));
      await expect(row.getByTestId('sale-status')).toHaveText('Certificada');
      await expect(page.getByTestId('new-sale')).toBeVisible();

      await row.getByTestId('sale-link').click();
      await expect(page).toHaveURL(new RegExp(`/ventas/${sale.id}$`));
      await expect(page.getByRole('heading', { name: sale.number, level: 1 })).toBeVisible();

      // The auditor reads the sales (sale.read) but may not issue one.
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto(`/ventas?q=${sale.number}`);
      await expect(auditor.getByRole('heading', { name: 'Facturas de venta', level: 1 })).toBeVisible();
      await expect(auditor.getByTestId('sales').locator(`tbody tr[data-number="${sale.number}"]`)).toHaveCount(1);
      await expect(auditor.getByTestId('new-sale')).toHaveCount(0);
    } finally {
      await voidSales(finance, [id]);
    }
  });
});

test.describe('UC-SAL-002 See a sale', () => {
  test('TC-SAL-002-01 sale page on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      // Slice 12d (BR-SAL-023): a manual discount carries the supervisor's proof, for the subtotal of 2 × Q5.00 + Q25.00.
      const discountCosignatureId = await coSignDiscount(page, { customerId: customer.id, subtotal: 3_500, discount: 350 });
      const issued = await issueSale(page, {
        customerId: customer.id,
        condition: 'CREDITO',
        discount: 350,
        discountCosignatureId,
        lines: [
          { code: SALE_PRODUCT, units: 2 },
          { code: SALE_SERVICE, units: 1 }
        ]
      });
      id = issued.id;
      const sale = await saleOf(page, issued.id);
      expect(sale.felStatus).toBe('CERTIFICADO');

      await page.goto(`/ventas?q=${sale.number}`);
      await page.getByTestId('sales').getByTestId('sale-link').click();
      await expect(page.getByRole('heading', { name: sale.number, level: 1 })).toBeVisible();
      await expect(status(page)).toHaveText('Certificada');
      const dte = page.getByTestId('sale-dte');
      await expect(dte).toContainText(sale.fel.uuid!);
      await expect(dte).toContainText(sale.fel.series!);
      await expect(dte).toContainText(sale.fel.number!);
      await expect(page.getByTestId('sale-data')).toContainText(CREDIT_CUSTOMER);

      // Each line shows the discount share, base and IVA the API computed (BR-SAL-005, BR-SAL-006).
      for (const line of sale.lines ?? []) {
        const row = page.getByTestId('sale-lines').locator(`tr[data-line="${line.lineNo}"]`);
        await expect(row.getByTestId('line-amount')).toHaveText(money(line.amount));
        await expect(row.getByTestId('line-discount')).toHaveText(money(line.discount));
        await expect(row.getByTestId('line-base')).toHaveText(money(line.base));
        await expect(row.getByTestId('line-vat')).toHaveText(money(line.vat));
      }
      await expect(page.getByTestId('total-base')).toHaveText(`Q ${money(sale.base)}`);
      await expect(page.getByTestId('total-vat')).toHaveText(`Q ${money(sale.vat)}`);
      await expect(page.getByTestId('total-total')).toHaveText(`Q ${money(sale.total)}`);
      await expect(page.getByTestId('sale-balance')).toHaveText(`Q ${money(sale.total)}`);
      await expect(page.getByTestId('due-date')).toHaveText(/\d{2}\/\d{2}\/\d{4}/);
      await expect(page.getByText(sale.entry.number)).toBeVisible();
      await expect(page.getByText(sale.costEntry!.number)).toBeVisible();
      // The seller issues and does not void (UC-SAL-004, segregation by profile); the finance manager does.
      await expect(page.getByTestId('void-sale')).toHaveCount(0);

      await finance.goto(`/ventas/${sale.id}`);
      await expect(finance.getByRole('heading', { name: sale.number, level: 1 })).toBeVisible();
      await expect(finance.getByTestId('void-sale')).toBeVisible();
    } finally {
      await voidSales(finance, [id]);
    }
  });
});

test.describe('UC-SAL-003 Issue a sale invoice', () => {
  test('TC-SAL-003-01 issue a credit sale on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      await page.goto('/ventas');
      await page.getByTestId('new-sale').getByRole('button').click();
      await expect(page.getByRole('heading', { name: 'Nueva factura', level: 1 })).toBeVisible();
      await creditHeader(page);
      await fillLine(page, 1, SALE_PRODUCT, '2');
      await expect(page.getByTestId('form-lines').locator('tr[data-line="1"]').getByTestId('line-stock')).toContainText('0101');
      await page.getByTestId('add-line').getByRole('button').click();
      await fillLine(page, 2, SALE_SERVICE, '1');
      await page.getByTestId('sale-discount').locator('input').fill('1.00');
      await page.getByTestId('sale-discount').locator('input').blur();
      await expect(page.getByTestId('form-discount')).toHaveText('Q 1.00');
      await expect(page.getByTestId('form-total')).toHaveText('Q 34.00');

      // The preview shows the receivables debit, the sales credits and the IVA before posting (BR-SAL-014).
      const preview = page.getByTestId('entry-preview');
      await expect(preview.locator('tr[data-preview="1"]')).toContainText('112010107');
      await expect(preview.locator('tr[data-preview="1"]')).toContainText('34.00');
      await expect(preview.locator('tr[data-preview="2"]')).toContainText('411010101');
      await expect(preview.locator('tr[data-preview="3"]')).toContainText('411010101');
      await expect(preview.locator('tr[data-preview="4"]')).toContainText('211020201');

      const answer = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('issue-sale').getByRole('button').click();
      // Slice 12d (BR-SAL-023): the manual discount asks the supervisor first.
      await supervisorSigns(page, 'Cliente frecuente del hotel');
      await confirmDialog(page, 'Emitir factura');
      const created = await answer;
      expect(created.status()).toBe(201);
      const sale = (await created.json()) as Awaited<ReturnType<typeof saleOf>>;
      id = sale.id;
      await expect(page.getByText(`Se emitió la factura ${sale.number}: certificada.`)).toBeVisible();
      await expect(page.getByTestId('discount-authorization')).toContainText('Cliente frecuente del hotel');
      await expect(page).toHaveURL(new RegExp(`/ventas/${sale.id}$`));
      await expect(status(page)).toHaveText('Certificada');
      await expect(page.getByTestId('sale-dte')).toContainText(sale.fel.number!);
      await expect(page.getByTestId('total-base')).toHaveText(`Q ${money(sale.base)}`);
      await expect(page.getByTestId('total-vat')).toHaveText(`Q ${money(sale.vat)}`);
      await expect(page.getByTestId('total-total')).toHaveText('Q 34.00');
    } finally {
      await voidSales(finance, [id]);
    }
  });

  test('TC-SAL-003-02 TC-SAL-003-29 issue a cash sale to the consumer final on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    // 7d (UC-SAL-003 E18): a cash sale in "Caja" needs the accountant's open cash session at the branch; the spec opens it through
    // the API first (its screens are the cash specs'), and the page proposes its branch.
    await ensureCashSession(page, await branchId(page, SALE_BRANCH));
    try {
      await page.goto('/ventas/nueva');
      await expect(page.getByRole('heading', { name: 'Nueva factura', level: 1 })).toBeVisible();
      // The consumer final is the default customer, with the notice of the limit; "Crédito" is not choosable for it.
      await expect(page.getByRole('combobox', { name: 'Cliente' })).toHaveValue(/Consumidor Final/);
      await expect(page.getByTestId('final-consumer-note')).toContainText('Q 2,500.00');
      await page.getByRole('combobox', { name: 'Condición' }).click();
      await expect(page.getByRole('option', { name: 'Crédito', exact: true })).toHaveAttribute('aria-disabled', 'true');
      await page.keyboard.press('Escape');
      await expect(page.getByRole('listbox')).toHaveCount(0);
      // The accountant holds no bank.read: a cash sale is received in "Caja" (UC-SAL-003 E17).
      await expect(page.getByTestId('sale-received-in')).toContainText('Caja');
      await pick(page, page, 'Sucursal', SALE_BRANCH);
      // The consumer final names no dimensions: the sales account's defaults are proposed (UC-SAL-003 step 1, TC-SAL-003-29).
      await expect(page.getByRole('combobox', { name: 'Centro de costo' })).toHaveValue(new RegExp(COST_CENTER.name));
      await expect(page.getByRole('combobox', { name: 'Línea de negocio' })).toHaveValue(new RegExp(BUSINESS_LINE.name));
      await fillLine(page, 1, SALE_PRODUCT, '2');
      await expect(page.getByTestId('form-total')).toHaveText('Q 10.00');

      const first = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('issue-sale').getByRole('button').click();
      await confirmDialog(page, 'Emitir factura');
      const sale = (await (await first).json()) as Awaited<ReturnType<typeof saleOf>>;
      id = sale.id;
      await expect(page.getByText(`Se emitió la factura ${sale.number}: certificada.`)).toBeVisible();
      await expect(status(page)).toHaveText('Certificada');

      // A second sale of Q2,500.00 to the consumer final is refused (BR-TAX-004): nothing is issued.
      await page.goto('/ventas/nueva');
      await pick(page, page, 'Sucursal', SALE_BRANCH);
      await pick(page, page, 'Centro de costo', COST_CENTER.name);
      await pick(page, page, 'Línea de negocio', BUSINESS_LINE.name);
      await fillLine(page, 1, SALE_SERVICE, '100');
      await expect(page.getByTestId('form-total')).toHaveText('Q 2,500.00');
      const second = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('issue-sale').getByRole('button').click();
      await confirmDialog(page, 'Emitir factura');
      expect((await second).status()).toBe(422);
      await expect(page.getByTestId('form-error')).toContainText('Consumidor Final solo se permite en montos menores a Q 2,500.00');
      await expect(page).toHaveURL(/\/ventas\/nueva$/);
    } finally {
      await voidSales(finance, [id]);
    }
  });
});

test.describe('UC-SAL-004 Void a sale', () => {
  test('TC-SAL-004-01 void on screen', async ({ page, browser }) => {
    const seller = await personPage(browser, USERS.sales);
    await signIn(page, USERS.finance);
    let id: string | null = null;
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      const stockBefore = (await stockByBranch(seller, SALE_PRODUCT))[SALE_BRANCH];
      const sale = await issueSale(seller, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_PRODUCT, units: 3 }] });
      id = sale.id;
      expect((await customerByName(seller, CREDIT_CUSTOMER)).receivablesBalance).toBe((customer.receivablesBalance ?? 0) + sale.total);
      expect((await stockByBranch(seller, SALE_PRODUCT))[SALE_BRANCH]).toBe(stockBefore - 3000);

      // The seller does not void.
      await seller.goto(`/ventas/${sale.id}`);
      await expect(seller.getByRole('heading', { name: sale.number, level: 1 })).toBeVisible();
      await expect(seller.getByTestId('void-sale')).toHaveCount(0);

      await page.goto(`/ventas/${sale.id}`);
      await page.getByTestId('void-sale').getByRole('button').click();
      await expect(page.getByRole('dialog')).toContainText(sale.fel.number!);
      await voidGoodsSale(page, 'Se facturó al cliente equivocado; se emite de nuevo.', NEVER_LEFT);
      await expect(page.getByText(`Se anuló la factura ${sale.number} y se canceló su DTE.`)).toBeVisible();
      await expect(status(page)).toHaveText('Anulada');
      await expect(page.getByTestId('state-note')).toContainText('Se facturó al cliente equivocado');
      const voided = await saleOf(page, sale.id);
      expect(voided.felStatus).toBe('ANULADO');
      await expect(page.getByTestId('reversal-link').first()).toHaveText(voided.reversal!.number);
      await expect(page.getByTestId('reversal-link').nth(1)).toHaveText(voided.costReversal!.number);
      await expect(page.getByTestId('void-sale')).toHaveCount(0);

      // The customer's balance and the product's stock are back.
      expect((await customerByName(seller, CREDIT_CUSTOMER)).receivablesBalance).toBe(customer.receivablesBalance);
      expect((await stockByBranch(seller, SALE_PRODUCT))[SALE_BRANCH]).toBe(stockBefore);
    } finally {
      await voidSales(page, [id]);
    }
  });
});

test.describe('UC-SAL-004 A void says what happened to the goods', () => {
  test('TC-SAL-004-47 a sale of goods voided with each outcome, and blocked while the customer has units', async ({ page, browser }) => {
    const seller = await personPage(browser, USERS.sales);
    await signIn(page, USERS.finance);
    const ids: string[] = [];
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      const stockBefore = (await stockByBranch(seller, SALE_PRODUCT))[SALE_BRANCH];
      const sold = (units: number) =>
        issueSale(seller, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_PRODUCT, units }] });
      const received = await sold(2);
      ids.push(received.id);
      const neverLeft = await sold(1);
      ids.push(neverLeft.id);
      expect(received.voidReturnsGoods).toBe(true);

      await page.goto(`/ventas/${received.id}`);
      await page.getByTestId('void-sale').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      const reason = dialog.getByRole('textbox', { name: /Motivo de la anulación/ });
      const confirm = dialog.getByRole('button', { name: 'Anular venta', exact: true });
      const reference = dialog.getByTestId('goods-reference');
      await expect(reason).toBeFocused();

      // Nothing answered: the reason and the goods are asked, and nothing is sent.
      await confirm.click();
      await expect(reason).toBeFocused();
      await expect(dialog.getByTestId('goods-outcome')).toContainText('Este campo es obligatorio.');

      // Units still with the customer: the void stops, and a partial credit note is the route.
      await dialog.getByRole('radio', { name: WITH_CUSTOMER }).check();
      await expect(dialog.getByTestId('goods-with-customer')).toContainText('haga una nota de crédito');
      await expect(dialog.getByTestId('void-goods-blocked')).toContainText('unidades que siguen con el cliente');
      await expect(confirm).toBeDisabled();
      await expect(reference).toHaveCount(0);

      // Received by the warehouse: a credit sale names the receipt.
      await dialog.getByRole('radio', { name: RECEIVED }).check();
      await expect(dialog.getByTestId('void-goods-blocked').locator('.text')).toHaveCount(0);
      await reason.fill('El cliente devolvió todo el pedido.');
      await confirm.click();
      await expect(reference).toContainText('Este campo es obligatorio.');
      await expect(reference.getByRole('textbox')).toBeFocused();
      await reference.getByRole('textbox').fill('AB');
      await confirm.click();
      await expect(reference).toContainText('Escriba al menos 3 caracteres.');
      expect((await saleOf(page, received.id)).felStatus).toBe('CERTIFICADO');

      await reference.getByRole('textbox').fill('REC-E2E-47');

      // The server's field errors show on their fields. The form does not let these faults be sent, so the answer is changed.
      await page.route(`**/api/v1/sales/${received.id}/void`, (route) =>
        route.fulfill({
          status: 400,
          json: {
            code: 'VALIDATION_FAILED',
            params: {},
            fieldErrors: [
              { field: 'reason', code: 'TOO_LONG', params: { max: 500 } },
              { field: 'goodsOutcome', code: 'NOT_ALLOWED_VALUE', params: {} },
              { field: 'goodsReference', code: 'NOT_ALLOWED_VALUE', params: {} }
            ],
            traceId: 'e2e'
          }
        })
      );
      await confirm.click();
      await expect(dialog.getByText('Revise los datos marcados.')).toBeVisible();
      await expect(dialog.getByText('Admite como máximo 500 caracteres.')).toBeVisible();
      await expect(dialog.getByTestId('goods-outcome')).toContainText('El valor no está permitido.');
      await expect(reference).toContainText('El valor no está permitido.');
      await page.unroute(`**/api/v1/sales/${received.id}/void`);

      // Edited fields lose the server's word, and the real request goes.
      await reason.fill('El cliente devolvió todo el pedido, completo.');
      await dialog.getByRole('radio', { name: NEVER_LEFT }).check();
      await dialog.getByRole('radio', { name: RECEIVED }).check();
      await reference.getByRole('textbox').fill('REC-E2E-47');
      await confirm.click();
      await expect(dialog).toHaveCount(0);
      await expect(status(page)).toHaveText('Anulada');
      await expect(page.getByText(RECEIVED, { exact: true })).toBeVisible();
      await expect(page.getByText('REC-E2E-47', { exact: true })).toBeVisible();
      expect(await saleOf(page, received.id)).toMatchObject({
        felStatus: 'ANULADO',
        goodsOutcome: 'RECIBIDA',
        goodsReference: 'REC-E2E-47',
        voidReturnsGoods: false
      });

      // Never left the warehouse: no receipt needed.
      await page.goto(`/ventas/${neverLeft.id}`);
      await page.getByTestId('void-sale').getByRole('button').click();
      await voidGoodsSale(page, 'La venta se facturó dos veces.', NEVER_LEFT);
      await expect(status(page)).toHaveText('Anulada');
      await expect(page.getByText(NEVER_LEFT, { exact: true })).toBeVisible();
      await expect(page.getByText('Recepción o acta')).toHaveCount(0);
      expect(await saleOf(page, neverLeft.id)).toMatchObject({ goodsOutcome: 'NO_SALIO', goodsReference: null });

      expect((await stockByBranch(seller, SALE_PRODUCT))[SALE_BRANCH]).toBe(stockBefore);

      // A cancellation that waits for the certifier shows them too. The e2e certifier cannot be made to wait, so the answer is changed.
      await page.route(`**/api/v1/sales/${neverLeft.id}`, async (route) => {
        const answer = await route.fetch();
        await route.fulfill({
          response: answer,
          json: { ...(await answer.json()), status: 'EMITIDA', felStatus: 'ANULACION_PENDIENTE', goodsReference: 'ACTA-12' }
        });
      });
      await page.reload();
      await expect(page.getByTestId('state-note')).toContainText('Anulación pendiente');
      await expect(page.getByText(NEVER_LEFT, { exact: true })).toBeVisible();
      await expect(page.getByText('ACTA-12', { exact: true })).toBeVisible();
    } finally {
      await voidSales(page, ids);
      await seller.context().close();
    }
  });
});

// T-TILL stage 3 (V344:R-74, R-74a): a sale to the consumer final takes no note and is corrected by voiding it; the store supervisor
// voids the till's cash ones. As the seeded cashier (`cajero@`), each test closing the session it leaves open and the finance manager
// voiding its sales afterwards.
const CONSUMER_PAGE_CUSTOMER = 'Panadería La Espiga';
const NO_NOTE = 'Consumidor Final: no admite notas de crédito ni de débito';
/** An ISO date as the screens write it. */
const shown = (iso: string): string => iso.split('-').reverse().join('/');
/** `voidableUntil` of a certified sale, from the API: the web never computes the term. */
const voidableUntil = async (page: Page, id: string): Promise<string> =>
  ((await saleOf(page, id)) as SaleJson & { voidableUntil: string }).voidableUntil;

const voidButton = (page: Page) => page.getByTestId('void-sale');

async function openSale(page: Page, sale: SaleJson): Promise<void> {
  await page.goto(`/ventas/${sale.id}`);
  await expect(page.getByRole('heading', { name: sale.number, level: 1 })).toBeVisible();
}

/**
 * The seeds hold no sale past its term: the sale's answer is changed to one that is, with the certifier's refusal of a cancellation
 * too, so both texts are read. The server's data is not touched.
 */
async function pastItsTerm(page: Page, id: string): Promise<void> {
  await page.route(`**/api/v1/sales/${id}`, async (route) => {
    const answer = await route.fetch();
    const body = (await answer.json()) as { fel: Record<string, unknown> };
    await route.fulfill({
      response: answer,
      json: { ...body, voidableUntil: '2026-01-31', fel: { ...body.fel, cancelRefusalCode: '5.3' } }
    });
  });
}

test.describe('UC-SAL-002 A sale to the consumer final', () => {
  test('TC-SAL-002-20 its page offers no note and says how it is corrected', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    try {
      await openSession(page);
      const sale = await counterSale(page, 1);
      const named = await issueSale(page, {
        customerId: (await customerByName(page, CONSUMER_PAGE_CUSTOMER)).id,
        condition: 'CONTADO',
        lines: [{ code: 'AB-002', units: 1 }]
      });
      ids.push(sale.id, named.id);
      const until = shown(await voidableUntil(page, sale.id));
      const text = page.getByTestId('final-consumer');

      for (const person of [page, finance]) {
        await openSale(person, sale);
        await expect(person.getByTestId('final-consumer')).toContainText(`${NO_NOTE}; solo se puede anular, hasta el ${until}.`);
        await expect(person.getByTestId('final-consumer')).toContainText('el supervisor de tienda');
        await expect(person.getByTestId('create-credit-note')).toHaveCount(0);
        await expect(person.getByTestId('create-debit-note')).toHaveCount(0);
      }
      // "Anular venta" is finance's; the cashier holds neither permission.
      await expect(voidButton(page)).toHaveCount(0);
      await expect(voidButton(finance).getByRole('button')).toBeEnabled();

      // After the term it says only that, and nothing advises a credit note.
      await pastItsTerm(finance, sale.id);
      await openSale(finance, sale);
      await expect(finance.getByTestId('final-consumer')).toHaveText(
        /Consumidor Final: el plazo para anular el DTE venció el 31\/01\/2026\.$/
      );
      await expect(finance.getByTestId('refusal-note')).toContainText(
        'El certificador rechazó la última anulación (código 5.3). La factura sigue vigente.'
      );
      await expect(voidButton(finance)).toHaveCount(0);
      await expect(finance.getByText('nota de crédito')).toHaveCount(0);

      // A named customer's sale keeps the note: the button, and after the term the advice.
      await openSale(page, named);
      await expect(page.getByTestId('create-credit-note')).toBeVisible();
      await expect(text).toHaveCount(0);
      await pastItsTerm(finance, named.id);
      await openSale(finance, named);
      await expect(finance.getByTestId('window-closed')).toContainText('corresponde una nota de crédito');
      await expect(finance.getByTestId('refusal-note')).toContainText('corresponde una nota de crédito');
    } finally {
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });

  test('TC-SAL-002-21 the store supervisor voids a cash sale of an open session', async ({ page, browser }) => {
    const cashier = await personPage(browser, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(cashier);
    try {
      await openSession(cashier);
      const first = await counterSale(cashier, 1);
      const second = await counterSale(cashier, 1);
      const card = await counterSale(cashier, 1, 'CARD');
      ids.push(first.id, second.id, card.id);
      await signIn(page, USERS.supervisor);

      // A card sale is finance's to void: the supervisor reads why there is no note, with no button.
      await openSale(page, card);
      await expect(page.getByTestId('final-consumer')).toContainText(NO_NOTE);
      await expect(voidButton(page)).toHaveCount(0);

      await openSale(page, first);
      await voidButton(page).getByRole('button').click();
      // A cash sale counted in a session asks no warehouse receipt, even when the warehouse received the goods (V344:N-103a).
      await voidGoodsSale(page, 'Se cobró un producto que el cliente no llevó.', RECEIVED);
      await expect(page.getByText(`Se anuló la factura ${first.number} y se canceló su DTE.`)).toBeVisible();
      await expect(page.getByTestId('sale-status')).toHaveText('Anulada');
      expect((await saleOf(page, first.id)).felStatus).toBe('ANULADO');

      // The session is closed while the question is open: the server refuses, and the page read again offers no button.
      await openSale(page, second);
      await voidButton(page).getByRole('button').click();
      await closeOpenSessions(cashier);
      const dialog = page.getByRole('dialog');
      // The consumer final takes no note: units still with the customer stop the void, and they must come back first.
      await dialog.getByRole('radio', { name: WITH_CUSTOMER }).check();
      await expect(dialog.getByTestId('goods-with-customer')).toContainText('no admite nota de crédito: la mercadería debe regresar');
      await expect(dialog.getByRole('button', { name: 'Anular venta', exact: true })).toBeDisabled();
      await dialog.getByRole('radio', { name: RECEIVED }).check();
      await dialog.getByRole('textbox', { name: /Motivo de la anulación/ }).fill('Se cobró un producto que el cliente no llevó.');
      await dialog.getByRole('button', { name: 'Anular venta', exact: true }).click();
      await expect(dialog.getByRole('alert')).toContainText('No tiene permiso para esta acción.');
      await dialog.getByRole('button', { name: 'Cancelar', exact: true }).click();
      await expect(dialog).toHaveCount(0);
      await expect(voidButton(page)).toHaveCount(0);
      await expect(page.getByTestId('final-consumer')).toContainText('si no, Finanzas');
      expect((await saleOf(page, second.id)).felStatus).toBe('CERTIFICADO');
    } finally {
      await closeOpenSessions(cashier);
      await voidSales(finance, ids);
    }
  });
});
