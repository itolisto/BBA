import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { closeOpenSessions, openSession, sessionOf } from './support/cash';
import { branchId, productByCode } from './support/inventory';
import { setCostCenterSettings, watchApi } from './support/lookups';
import { COST_CENTER, SALE_BRANCH, dimensionId, money, saleOf, voidSales } from './support/sales';
import { USERS, expireAccessToken, fillSignIn, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';
import { pick } from './support/purchase-orders';
import { freeTerminal } from './support/terminals';

/**
 * The counter "Punto de venta" (UC-SAL-003 A11 over UC-POS-003) as the seeded cashier of the first demo company (`cajero@`). Each
 * test starts and ends by closing whatever session the cashier left open, balanced; the sales it issues are voided afterwards by the
 * finance manager, which gives the stock back (a sale is never deleted). "Leaving with an open ticket" (UC-SAL-003 A11) lives here
 * with its sign-out and ended-session cases (UC-AUTH-003, UC-AUTH-002): they all need a ticket.
 */

const expectedCash = (page: Page) => page.getByTestId('counter-expected');

/** Adds a product to the ticket by its code, as a barcode reader would: the code, then its option. */
async function addProduct(page: Page, code: string): Promise<void> {
  const search = page.getByTestId('counter-product').getByRole('combobox');
  await search.fill(code);
  await page
    .getByRole('option', { name: new RegExp(code) })
    .first()
    .click();
  await expect(search).toHaveValue('');
}

const ticketRows = (page: Page) => page.getByTestId('ticket-lines').locator('tbody tr');

/** The seeded cashier, a session open and, reached from the menu, the counter with one line in the ticket. */
async function counterWithTicket(page: Page): Promise<void> {
  await signIn(page, USERS.cashier);
  await closeOpenSessions(page);
  await openSession(page);
  await openMenuEntry(page, 'counter');
  await addProduct(page, 'AB-002');
  await expect(ticketRows(page)).toHaveCount(1);
}

/** "Cobrar" in cash with Q10.00 received: "Emitir factura" is ready. */
async function readyToIssue(page: Page): Promise<void> {
  await page.getByTestId('counter-pay').getByRole('button').click();
  await page.getByTestId('counter-tendered').locator('input').fill('10.00');
}

test.describe('UC-POS-003 Open a cash session', () => {
  test('TC-POS-003-01 open on screen', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await closeOpenSessions(page);
    // Slice 15b (BR-POS-010): other specs' sessions at 0101 may hold the seeded terminals; make sure one is free to be proposed.
    await freeTerminal(page, await branchId(page, SALE_BRANCH));
    try {
      await openMenuEntry(page, 'counter');
      await expect(page.getByRole('heading', { name: 'Punto de venta', level: 1 })).toBeVisible();
      await page.getByTestId('counter-open-session').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: 'Apertura de caja' })).toBeVisible();
      await dialog.getByRole('combobox', { name: 'Sucursal' }).click();
      await page.getByRole('option', { name: /^0101/ }).click();
      // The branch's free terminals, the first proposed (UC-POS-012 A1).
      await expect(dialog.getByTestId('open-terminal').getByRole('combobox')).not.toHaveText('');
      await dialog.getByTestId('open-float').locator('input').fill('500.00');
      await dialog.getByTestId('confirm-open').getByRole('button').click();

      await expect(
        page.getByText(/Caja CAJ-\d{4}-\d{6} abierta con un fondo de Q 500\.00\. Ya puede registrar ventas y cobros\./)
      ).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(page.getByTestId('counter-session')).toContainText('0101');
      await expect(page.getByTestId('counter-session-link')).toHaveText(/^CAJ-\d{4}-\d{6}$/);
      await expect(expectedCash(page)).toHaveText('Q 500.00');
    } finally {
      // Closed with the count of Q500.00: no difference.
      await closeOpenSessions(page);
    }
  });

  test('TC-POS-003-18 the cashier opens a session from the branch picker with the lookup only', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await closeOpenSessions(page);
    await freeTerminal(page, await branchId(page, SALE_BRANCH));
    const api = watchApi(page);
    try {
      await page.goto('/ventas/caja');
      await expect(page.getByRole('heading', { name: 'Caja', level: 1 })).toBeVisible();
      await page.getByTestId('open-session').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: 'Apertura de caja' })).toBeVisible();
      await dialog.getByRole('combobox', { name: 'Sucursal' }).click();

      // The picker lists the active branches: code and name, nothing of a region, a department or an establishment.
      const lookup = (await (await page.request.get('/api/v1/dimension-lookup/branches?size=200')).json()) as {
        items: { id: string; code: string; name: string }[];
      };
      expect(lookup.items.length).toBeGreaterThan(0);
      for (const item of lookup.items) expect(Object.keys(item).sort()).toEqual(['code', 'id', 'name']);
      const options = page.getByRole('option');
      await expect(options).toHaveCount(lookup.items.length);
      for (const item of lookup.items) await expect(options.filter({ hasText: item.code }).first()).toContainText(item.name);

      await page.getByRole('option', { name: /^0101/ }).click();
      await expect(dialog.getByTestId('open-terminal').getByRole('combobox')).not.toHaveText('');
      await dialog.getByTestId('open-float').locator('input').fill('200.00');
      await dialog.getByTestId('confirm-open').getByRole('button').click();
      await expect(page.getByText(/Caja CAJ-\d{4}-\d{6} abierta con un fondo de Q 200\.00\./)).toBeVisible();
      await expect(dialog).toHaveCount(0);

      expect(api.requests.some((line) => line.startsWith('GET /api/v1/dimension-lookup/branches'))).toBe(true);
      expect(api.screenReads()).toEqual([]);
      expect(api.forbidden).toEqual([]);
    } finally {
      await closeOpenSessions(page);
    }
  });

  test('TC-POS-003-10 a counter sale on screen', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    try {
      const session = await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      await expect(expectedCash(page)).toHaveText('Q 0.00');

      // The product twice: one line, quantity 2 (Q5.00 each).
      await addProduct(page, 'AB-002');
      await addProduct(page, 'AB-002');
      const lines = page.getByTestId('ticket-lines').locator('tbody tr');
      await expect(lines).toHaveCount(1);
      await expect(lines.first().getByTestId('ticket-quantity')).toHaveText('2');
      await expect(page.getByTestId('counter-total')).toHaveText('Q 10.00');

      await page.getByTestId('counter-pay').getByRole('button').click();
      // "Transferencia" is not offered to the cashier (no bank.read, UC-SAL-003 E17).
      await page.getByRole('combobox', { name: '¿Cómo paga el cliente?' }).click();
      await expect(page.getByRole('option', { name: 'Transferencia' })).toHaveCount(0);
      await page.getByRole('option', { name: 'Efectivo' }).click();
      await page.getByTestId('counter-tendered').locator('input').fill('100.00');
      await expect(page.getByTestId('counter-change')).toHaveText('Q 90.00');
      const first = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('counter-issue').getByRole('button').click();
      const cash = (await (await first).json()) as { id: string; number: string };
      ids.push(cash.id);
      await expect(page.getByTestId('counter-issued')).toContainText(`Se emitió la factura ${cash.number}: certificada. Vuelto: Q 90.00.`);
      await expect(page.getByTestId('ticket-empty')).toBeVisible();
      await expect(expectedCash(page)).toHaveText('Q 10.00');

      // A second ticket paid by card: counted apart, the expected cash does not move.
      await addProduct(page, 'AB-002');
      await page.getByTestId('counter-pay').getByRole('button').click();
      await page.getByRole('combobox', { name: '¿Cómo paga el cliente?' }).click();
      await page.getByRole('option', { name: 'Tarjeta' }).click();
      await expect(page.getByTestId('counter-tendered')).toHaveCount(0);
      await page.getByTestId('counter-reference').getByRole('textbox').fill('VOU-15B');
      const second = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('counter-issue').getByRole('button').click();
      const card = (await (await second).json()) as { id: string; number: string };
      ids.push(card.id);
      await expect(page.getByTestId('counter-issued')).toContainText(`Se emitió la factura ${card.number}: certificada.`);
      await expect(expectedCash(page)).toHaveText('Q 10.00');

      const counted = await sessionOf(page, session.id);
      expect(counted.cashSales).toBe(1_000);
      expect(counted.cardSales).toBe(500);
      expect((await saleOf(page, cash.id)) as unknown as { cashTendered: number }).toMatchObject({ cashTendered: 10_000 });
    } finally {
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });

  test('TC-POS-003-11 the counter refuses without a session and below the total', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await closeOpenSessions(page);
    try {
      // No open session: "Abrir caja" and no ticket.
      await page.goto('/ventas/punto-de-venta');
      await expect(page.getByTestId('counter-no-session')).toBeVisible();
      await expect(page.getByTestId('counter-open-session')).toBeVisible();
      await expect(page.getByTestId('counter-product')).toHaveCount(0);

      // With one: a cash received below the total is refused on "Emitir factura", with the message.
      await openSession(page);
      await page.reload();
      await addProduct(page, 'AB-002');
      await page.getByTestId('counter-pay').getByRole('button').click();
      // GAP-SALES-06: no error before the cashier types or presses "Emitir factura".
      await expect(page.getByTestId('counter-short')).toHaveCount(0);
      await page.getByTestId('counter-issue').getByRole('button').click();
      await expect(page.getByTestId('counter-short')).toBeVisible();
      await page.getByTestId('counter-tendered').locator('input').fill('4.99');
      await expect(page.getByTestId('counter-short')).toHaveText('Ingrese el efectivo recibido; no puede ser menor que el total (Q 5.00).');
      // "Emitir factura" stays enabled: a short cash is refused on the press, with the message.
      await page.getByTestId('counter-issue').getByRole('button').click();
      await expect(page.getByTestId('counter-short')).toBeVisible();
      await expect(page.getByTestId('counter-issued')).toHaveCount(0);
      await page.getByTestId('counter-tendered').locator('input').fill(money(500));
      await expect(page.getByTestId('counter-short')).toHaveCount(0);
      await expect(page.getByTestId('counter-issue').getByRole('button')).toBeEnabled();
    } finally {
      await closeOpenSessions(page);
    }
  });

  test('TC-POS-003-15 enter at the counter', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await closeOpenSessions(page);
    try {
      await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      const search = page.getByTestId('counter-product').getByRole('combobox');
      const lines = page.getByTestId('ticket-lines').locator('tbody tr');

      // A barcode reader types the exact code and Enter: that product, though other codes contain the text (P1 of the parity check).
      await search.fill('ab-002');
      await search.press('Enter');
      await expect(lines).toHaveCount(1);
      await expect(lines.first()).toHaveAttribute('data-product', 'AB-002');
      await expect(search).toHaveValue('');

      // A text several products match and no code equals: nothing is added and the list stays for the choice.
      await search.fill('AB-00');
      await search.press('Enter');
      await expect(page.getByTestId('counter-error')).toHaveText('Hay varios productos. Seleccione el correcto en la lista.');
      await expect(lines).toHaveCount(1);
      await expect(page.getByRole('option').first()).toBeVisible();
    } finally {
      await closeOpenSessions(page);
    }
  });
});

/**
 * Sets (or, with null, removes) a product's own price at a branch through the API as [page]'s user (`sale_price.update`), with the
 * row's version from the price list as `If-Match` (0 when the branch has none).
 */
async function putBranchPrice(page: Page, code: string, unitPrice: number | null): Promise<void> {
  const branch = await branchId(page, SALE_BRANCH);
  const list = await page.request.get(`/api/v1/sale-prices?branchId=${branch}&q=${encodeURIComponent(code)}&size=200`);
  const items = ((await list.json()) as { items: { product: { code: string }; branchPriceVersion: number }[] }).items;
  const version = items.find((item) => item.product.code === code)?.branchPriceVersion ?? 0;
  if (unitPrice === null && version === 0) return;
  const product = await productByCode(page, code);
  const answer = await page.request.put(`/api/v1/products/${product.id}/branch-prices/${branch}`, {
    data: { unitPrice, reason: 'e2e: precio de mostrador de prueba', confirmBelowCost: true },
    headers: await headers(page, { 'If-Match': `"${version}"` })
  });
  if (!answer.ok()) throw new Error(`the branch price answered ${answer.status()}: ${await answer.text()}`);
}

test.describe('UC-SAL-003 Issue a sale at the counter', () => {
  test('TC-SAL-003-95 the cashier issues at the counter with the lookups only', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const admin = await personPage(browser, USERS.admin);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    // The sales account (the SALES role) requires a cost centre and names "02 Ventas" as its default (the seeds' own setting, made
    // sure here and put back in `finally`).
    const restore = await setCostCenterSettings(admin, '411010101', 'INCOME', {
      require: true,
      costCenterId: await dimensionId(admin, 'cost-centers', COST_CENTER.code)
    });
    const api = watchApi(page);
    try {
      await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      await expect(expectedCash(page)).toHaveText('Q 0.00');
      await addProduct(page, 'AB-002');
      await page.getByTestId('counter-pay').getByRole('button').click();
      await page.getByRole('combobox', { name: '¿Cómo paga el cliente?' }).click();
      await page.getByRole('option', { name: 'Efectivo' }).click();
      await page.getByTestId('counter-tendered').locator('input').fill('10.00');
      const issued = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('counter-issue').getByRole('button').click();
      const created = await issued;
      expect(created.status()).toBe(201);
      const sale = (await created.json()) as { id: string; number: string };
      ids.push(sale.id);
      await expect(page.getByTestId('counter-issued')).toContainText(`Se emitió la factura ${sale.number}`);

      // The cost centre "Ventas" went with no dimension picker touched, on the sale and on the entry's sales line.
      const issuedSale = await saleOf(page, sale.id);
      expect(['CERTIFICADO', 'PENDIENTE']).toContain(issuedSale.felStatus);
      const full = issuedSale as unknown as { costCenter: { code: string } | null };
      expect(full.costCenter?.code).toBe(COST_CENTER.code);
      const entry = (await (await finance.request.get(`/api/v1/journal-entries/${issuedSale.entry.id}`)).json()) as {
        lines: { account: { code: string }; costCenter: { code: string } | null }[];
      };
      expect(entry.lines.find((line) => line.account.code === '411010101')?.costCenter?.code).toBe(COST_CENTER.code);

      expect(api.requests.some((line) => line.startsWith('GET /api/v1/account-lookup'))).toBe(true);
      expect(api.screenReads()).toEqual([]);
      expect(api.forbidden).toEqual([]);
    } finally {
      await restore();
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });

  test('TC-SAL-003-56 the list price moved while the ticket was open', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    // The finance manager (FIN_GER) sets prices (`sale_price.update`) and voids the sale afterwards.
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    try {
      await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      await addProduct(page, 'AB-002');
      await addProduct(page, 'AB-002');
      await expect(page.getByTestId('counter-total')).toHaveText('Q 10.00');

      // Meanwhile the list price at the branch moves to Q6.00: the server refuses the ticket's Q5.00 (no supervisor's proof).
      await putBranchPrice(finance, 'AB-002', 600);
      await page.getByTestId('counter-pay').getByRole('button').click();
      await page.getByTestId('counter-tendered').locator('input').fill('100.00');
      await page.getByTestId('counter-issue').getByRole('button').click();
      await expect(page.getByTestId('counter-error')).toHaveText(
        'El precio de lista cambió. Revise el nuevo total antes de cobrar. Total anterior: Q 10.00; nuevo total: Q 12.00.'
      );
      await expect(page.getByTestId('counter-total')).toHaveText('Q 12.00');
      await expect(page.getByTestId('ticket-lines').locator('tbody tr').first().getByTestId('ticket-price')).toContainText('6.00');

      // Charging again asks first; once confirmed, the sale is issued at the new total.
      await page.getByTestId('counter-issue').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: '¿Cobrar el nuevo total?' })).toBeVisible();
      await expect(dialog).toContainText('el total pasó de Q 10.00 a Q 12.00');
      const issued = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await dialog.getByRole('button', { name: 'Cobrar nuevo total' }).click();
      const sale = (await (await issued).json()) as { id: string; number: string; total: number };
      expect((await issued).status()).toBe(201);
      ids.push(sale.id);
      await expect(page.getByTestId('counter-issued')).toContainText(`Se emitió la factura ${sale.number}`);
      expect(sale.total).toBe(1_200);
    } finally {
      // The price first: a failed void must not leave the branch price behind for other specs.
      await putBranchPrice(finance, 'AB-002', null);
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });

  test('TC-SAL-003-96 "Emitir" pressed twice while the account is looked up issues one sale', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const admin = await personPage(browser, USERS.admin);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    await closeOpenSessions(page);
    // A state the seeds do not have, made with `page.route` (web/CLAUDE.md, "Tests"): every customer names an account of its own,
    // which no role names, so the issue has to look it up, and the lookup is slow.
    const accounts = (await (await admin.request.get('/api/v1/accounts?size=200&page=1')).json()) as {
      items: { id: string; code: string; name: string }[];
    };
    const own = accounts.items[accounts.items.length - 1];
    await page.route('**/api/v1/customers?*', async (route) => {
      const answer = await route.fetch();
      const body = (await answer.json()) as { items: Record<string, unknown>[] };
      for (const item of body.items) item['receivablesAccount'] = { id: own.id, code: own.code, name: own.name };
      await route.fulfill({ response: answer, json: body });
    });
    let lookups = 0;
    await page.route(`**/api/v1/account-lookup?*${own.id}*`, async (route) => {
      lookups += 1;
      await new Promise((resolve) => setTimeout(resolve, 600));
      await route.continue();
    });
    let posts = 0;
    page.on('request', (request) => {
      if (request.method() === 'POST' && new URL(request.url()).pathname === '/api/v1/sales') posts += 1;
    });
    try {
      await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      await addProduct(page, 'AB-002');
      await page.getByTestId('counter-pay').getByRole('button').click();
      await page.getByRole('combobox', { name: '¿Cómo paga el cliente?' }).click();
      await page.getByRole('option', { name: 'Efectivo' }).click();
      await page.getByTestId('counter-tendered').locator('input').fill('10.00');
      const issued = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('counter-issue').getByRole('button').dblclick();
      const created = await issued;
      expect(created.status()).toBe(201);
      const sale = (await created.json()) as { id: string; number: string };
      ids.push(sale.id);
      await expect(page.getByTestId('counter-issued')).toContainText(`Se emitió la factura ${sale.number}`);
      await expect(page.getByTestId('counter-error')).toHaveCount(0);
      expect(lookups).toBe(1);
      expect(posts).toBe(1);
    } finally {
      await page.unrouteAll({ behavior: 'ignoreErrors' });
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });
});

test.describe('UC-SAL-003 Review a price from the counter (G-43)', () => {
  test('TC-SAL-003-76 "Revisar precio" opens the pricing page for the branch and the product', async ({ page, browser }) => {
    // The administrator holds every code: the counter's (`sale.create`, `cash.operate`) and the review's (`sale_price.update` with
    // `stock_cost.read`); the seeded cashier holds neither of the latter two. Nothing is saved: the dialog is closed with Escape.
    await signIn(page, USERS.admin);
    const cashier = await personPage(browser, USERS.cashier);
    await closeOpenSessions(page);
    await closeOpenSessions(cashier);
    try {
      const session = await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      await addProduct(page, 'AB-002');
      const total = await page.getByTestId('counter-total').innerText();
      const line = page.getByTestId('ticket-lines').locator('tbody tr').first();
      const opened = page.context().waitForEvent('page');
      await line.getByTestId('ticket-review-price').getByRole('button').click();
      const pricing = await opened;
      await expect(pricing.getByRole('heading', { name: 'Fijación de precios', level: 1 })).toBeVisible();
      const dialog = pricing.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: 'Fijar precio de AB-002' })).toBeVisible();
      // The product leaves the URL once handled; the branch and the search stay.
      await expect(pricing).toHaveURL(new RegExp(`sucursal=${session.branch.id}`));
      await expect(pricing).toHaveURL(/q=AB-002/);
      await expect(pricing).not.toHaveURL(/producto=/);
      await pricing.keyboard.press('Escape');
      await expect(dialog).toHaveCount(0);
      await expect(pricing.getByTestId('price-list').locator('tbody tr[data-code="AB-002"]')).toHaveCount(1);
      await pricing.close();
      // The ticket is as it was.
      await expect(page.getByTestId('counter-total')).toHaveText(total);
      // The administrator's session closed before the cashier opens one, so the two never hold 0101's terminals at once.
      await closeOpenSessions(page);

      await openSession(cashier);
      await cashier.goto('/ventas/punto-de-venta');
      await addProduct(cashier, 'AB-002');
      await expect(cashier.getByTestId('ticket-lines').locator('tbody tr').first().getByTestId('ticket-change-price')).toBeVisible();
      await expect(cashier.getByTestId('ticket-review-price')).toHaveCount(0);
    } finally {
      await closeOpenSessions(page);
      await closeOpenSessions(cashier);
    }
  });
});

test.describe('UC-SAL-003 Leaving with an open ticket (A11)', () => {
  const QUESTION = '¿Descartar el ticket y salir?';
  const BUSY = 'La factura se está emitiendo. Espere a que termine para salir.';
  const COUNTER = /\/ventas\/punto-de-venta/;
  const RECEIPTS = /\/ventas\/cobros$/;

  test('TC-SAL-003-97 a menu link and Back with a ticket ask first', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await closeOpenSessions(page);
    try {
      await openSession(page);
      // Three pages of the app, so Back has a page behind the counter and one more behind that.
      await openMenuEntry(page, 'sale-invoices');
      await openMenuEntry(page, 'receipts');
      await expect(page).toHaveURL(RECEIPTS);
      await openMenuEntry(page, 'counter');
      await addProduct(page, 'AB-002');
      const question = page.getByRole('dialog', { name: QUESTION });

      // A menu link: staying keeps the ticket.
      await openMenuEntry(page, 'receipts');
      await expect(question).toContainText('El ticket tiene 1 producto(s) sin facturar y se perderá.');
      await question.getByRole('button', { name: 'Seguir con el ticket' }).click();
      await expect(question).toHaveCount(0);
      await expect(page).toHaveURL(COUNTER);
      await expect(ticketRows(page)).toHaveCount(1);

      // Back, refused: the counter and its ticket stay.
      await page.goBack();
      await question.getByRole('button', { name: 'Seguir con el ticket' }).click();
      await expect(question).toHaveCount(0);
      await expect(page).toHaveURL(COUNTER);
      await expect(ticketRows(page)).toHaveCount(1);

      // Back again while the question is open: it never stacks a second one; it closes, and the person stays.
      await page.goBack();
      await expect(question).toBeVisible();
      await page.goBack();
      await expect(question).toHaveCount(0);
      await expect(page).toHaveURL(COUNTER);
      await expect(ticketRows(page)).toHaveCount(1);
      await expect(page.getByRole('dialog')).toHaveCount(0);

      // A second Back still works: it goes one page back, not two.
      await page.goBack();
      await question.getByRole('button', { name: 'Descartar y salir' }).click();
      // The page itself, not the address: after a Back the browser shows the address before the router has finished.
      await expect(page.getByRole('heading', { name: 'Cobros', level: 1 })).toBeVisible();
      await expect(page).toHaveURL(RECEIPTS);

      // The ticket is gone, and an empty one asks nothing, whoever is chosen.
      await openMenuEntry(page, 'counter');
      await expect(page.getByTestId('ticket-lines')).toHaveCount(0);
      await openMenuEntry(page, 'receipts');
      await expect(page).toHaveURL(RECEIPTS);
      await expect(page.getByRole('dialog')).toHaveCount(0);
    } finally {
      await closeOpenSessions(page);
    }
  });

  test('TC-SAL-003-98 reloading with a ticket brings the prompt of the browser', async ({ page }) => {
    try {
      await counterWithTicket(page);
      const asked = page.waitForEvent('dialog');
      // Not awaited: the reload waits for the prompt's answer.
      const reload = page.evaluate(() => location.reload());
      const prompt = await asked;
      expect(prompt.type()).toBe('beforeunload');
      await prompt.dismiss();
      await reload;
      await expect(ticketRows(page)).toHaveCount(1);

      // With the ticket emptied the browser asks nothing.
      await page.getByTestId('ticket-clear').getByRole('button').click();
      await page.getByRole('dialog').getByRole('button', { name: 'Vaciar ticket' }).click();
      await expect(page.getByTestId('ticket-lines')).toHaveCount(0);
      const prompts: string[] = [];
      page.on('dialog', (dialog) => {
        prompts.push(dialog.type());
        void dialog.accept();
      });
      await page.reload();
      await expect(page.getByTestId('counter-product')).toBeVisible();
      expect(prompts).toEqual([]);
    } finally {
      await closeOpenSessions(page);
    }
  });

  test('TC-SAL-003-99 the counter cannot be left while the sale is being sent', async ({ page, browser }) => {
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    let release: () => void = () => undefined;
    const held = new Promise<void>((resolve) => (release = resolve));
    try {
      await counterWithTicket(page);
      // A state the seeds do not have, made with `page.route` (web/CLAUDE.md, "Tests"): the sale is slow to answer.
      await page.route('**/api/v1/sales', async (route) => {
        if (route.request().method() === 'POST') await held;
        await route.continue();
      });
      await readyToIssue(page);
      const sent = page.waitForRequest((request) => request.url().endsWith('/api/v1/sales') && request.method() === 'POST');
      const issued = page.waitForResponse((response) => response.url().endsWith('/api/v1/sales') && response.request().method() === 'POST');
      await page.getByTestId('counter-issue').getByRole('button').click();
      await sent;

      await openMenuEntry(page, 'receipts');
      await expect(page.getByText(BUSY)).toBeVisible();
      await expect(page).toHaveURL(COUNTER);
      await page.getByRole('button', { name: 'Cerrar sesión' }).click();
      await expect(page.getByText(BUSY)).toBeVisible();
      await expect(page.getByRole('dialog')).toHaveCount(0);

      release();
      const sale = (await (await issued).json()) as { id: string; number: string };
      ids.push(sale.id);
      await expect(page.getByTestId('counter-issued')).toContainText(`Se emitió la factura ${sale.number}`);
      await openMenuEntry(page, 'receipts');
      await expect(page).toHaveURL(RECEIPTS);
      await expect(page.getByRole('dialog')).toHaveCount(0);
    } finally {
      release();
      await page.unrouteAll({ behavior: 'ignoreErrors' });
      await closeOpenSessions(page);
      await voidSales(finance, ids);
    }
  });
});

test.describe('UC-AUTH-003 Sign out with an open ticket', () => {
  test('TC-AUTH-003-09 one question, with the ticket as its warning', async ({ page }) => {
    try {
      await counterWithTicket(page);
      await page.getByRole('button', { name: 'Cerrar sesión' }).click();
      const dialog = page.getByRole('dialog', { name: '¿Salir de BBA CORE?' });
      await expect(dialog).toContainText('El ticket tiene 1 producto(s) sin facturar y se perderá.');
      await expect(page.getByRole('dialog')).toHaveCount(1);
      await dialog.getByRole('button', { name: 'Cancelar' }).click();
      await expect(dialog).toHaveCount(0);
      await expect(ticketRows(page)).toHaveCount(1);

      // Signing out closes no session, so the cashier's is closed by signing in again (`finally`).
      await page.getByRole('button', { name: 'Cerrar sesión' }).click();
      await dialog.getByRole('button', { name: 'Salir' }).click();
      await expect(page).toHaveURL(/\/ingresar$/);
      await expect(page.getByRole('dialog')).toHaveCount(0);
    } finally {
      await signIn(page, USERS.cashier);
      await closeOpenSessions(page);
    }
  });
});

test.describe('UC-AUTH-002 A session that ends with an open ticket', () => {
  test('TC-AUTH-002-13 the session expires: sign-in with no question', async ({ page }) => {
    try {
      await counterWithTicket(page);
      await readyToIssue(page);
      await expireAccessToken(page.context());
      // As TC-AUTH-002-10: the renewal is refused, a state the seeds cannot make.
      await page.route('**/api/v1/auth/refresh', (route) =>
        route.fulfill({
          status: 401,
          contentType: 'application/json',
          body: JSON.stringify({ code: 'AUTH_SESSION_EXPIRED', params: {}, fieldErrors: [], traceId: 't' })
        })
      );
      // The call that finds the session ended is the sale itself, so the counter is sending when it is taken away.
      await page.getByTestId('counter-issue').getByRole('button').click();
      await expect(page).toHaveURL(/\/ingresar\?volver=/);
      await expect(page.getByRole('dialog')).toHaveCount(0);
      await expect(page.getByText(/La factura se está emitiendo/)).toHaveCount(0);

      await page.unroute('**/api/v1/auth/refresh');
      await fillSignIn(page, USERS.cashier);
      await expect(page).toHaveURL(/\/ventas\/punto-de-venta/);
      await expect(page.getByTestId('counter-product')).toBeVisible();
      await expect(page.getByTestId('ticket-lines')).toHaveCount(0);
    } finally {
      await page.unrouteAll({ behavior: 'ignoreErrors' });
      await closeOpenSessions(page);
    }
  });
});

test.describe('UC-SAL-003 The payment panel of the counter (A11, E9)', () => {
  const ASSOCIATE = 'Lucía Morales Ejemplo';
  const EMPLOYEE = 'Jorge Castillo Ejemplo';
  const NIT_CUSTOMER = 'Panadería La Espiga';
  const HINT = 'Consumidor Final: esta factura no admitirá nota de crédito; solo otra persona podrá anularla, hasta fin de mes.';
  const OVER = 'Consumidor Final solo se permite en montos menores a Q 2,500.00.';

  const customerBox = (page: Page) => page.getByTestId('counter-customer').getByRole('combobox');

  test('TC-SAL-003-100 the receiver and the subtotal before the discount', async ({ page }) => {
    await signIn(page, USERS.cashier);
    await closeOpenSessions(page);
    try {
      await openSession(page);
      await page.goto('/ventas/punto-de-venta');
      await addProduct(page, 'AB-002');
      const receiver = page.getByTestId('counter-receiver');
      const subtotal = page.getByTestId('counter-subtotal');
      const notice = page.getByTestId('counter-final-consumer');

      // The consumer final: its receiver, no discount, and below the limit no notice until the payment is open.
      await expect(receiver).toContainText('Consumidor Final · CF');
      await expect(subtotal).toHaveCount(0);
      await expect(notice).toHaveCount(0);
      await page.getByTestId('counter-pay').getByRole('button').click();
      await expect(notice).toHaveCount(1);
      await expect(notice).toContainText(HINT);
      await expect(notice.getByTestId('counter-identify')).toBeVisible();
      await expect(page.getByTestId('counter-issue').getByRole('button')).toBeEnabled();
      await expect(page.getByTestId('counter-over-limit')).toHaveCount(0);

      // A company with a NIT and no discount.
      await pick(page, page.getByTestId('counter-customer'), 'Cliente', NIT_CUSTOMER);
      await expect(receiver).toContainText(`${NIT_CUSTOMER} · NIT 14142135`);
      await expect(subtotal).toHaveCount(0);
      await expect(notice).toHaveCount(0);

      // An employee identified by a CUI. The seeded employee rate is 0: no discount, so no subtotal.
      await pick(page, page.getByTestId('counter-customer'), 'Cliente', EMPLOYEE);
      await expect(receiver).toContainText(`${EMPLOYEE} · CUI 0123456789999`);
      await expect(page.getByTestId('counter-associate')).toHaveCount(0);
      await expect(subtotal).toHaveCount(0);

      // An associate: 5 % of Q5.00 off the subtotal.
      await pick(page, page.getByTestId('counter-customer'), 'Cliente', ASSOCIATE);
      await expect(receiver).toContainText(`${ASSOCIATE} · NIT 4455667K`);
      await expect(subtotal).toHaveText('Q 5.00');
      await expect(page.getByTestId('counter-associate')).toHaveText('− Q 0.25');
      await expect(page.getByTestId('counter-total')).toHaveText('Q 4.75');
    } finally {
      await closeOpenSessions(page);
    }
  });

  test('TC-SAL-003-101 the consumer final at the limit is warned before anything is sent', async ({ page, browser }) => {
    const sales = await personPage(browser, USERS.sales);
    await signIn(page, USERS.cashier);
    await closeOpenSessions(page);
    await closeOpenSessions(sales);
    const posted: string[] = [];
    for (const person of [page, sales]) {
      person.on('request', (request) => {
        if (request.method() === 'POST' && request.url().endsWith('/api/v1/sales')) posted.push(request.url());
      });
    }
    /** 100 deliveries at Q25.00: Q2,500.00 exactly, the limit itself (BR-TAX-004). */
    const atTheLimit = async (person: Page) => {
      await openSession(person);
      await person.goto('/ventas/punto-de-venta');
      await person.getByTestId('counter-quantity').getByRole('textbox').fill('100');
      await addProduct(person, 'SV-001');
      await expect(person.getByTestId('counter-total')).toHaveText('Q 2,500.00');
    };
    try {
      await atTheLimit(page);
      const notice = page.getByTestId('counter-final-consumer');
      // From the ticket on, before "Cobrar". The cashier may not request a customer.
      await expect(notice).toHaveCount(1);
      await expect(notice).toContainText(OVER);
      await expect(notice).toContainText('alguien de Ventas debe solicitarlo');
      await expect(page.getByTestId('counter-request-customer')).toHaveCount(0);

      await page.getByTestId('counter-pay').getByRole('button').click();
      await expect(notice).toHaveCount(1);
      await expect(notice).not.toContainText(HINT);
      await expect(page.getByTestId('counter-issue').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('counter-over-limit')).toHaveText(/Falta identificar al cliente\./);

      // "Identificar al cliente" reads the customers again and leaves the box ready to type in.
      const read = page.waitForResponse((response) => /\/api\/v1\/customers\?.*ACTIVO/.test(response.url()));
      await notice.getByTestId('counter-identify').getByRole('button').click();
      await read;
      await expect(customerBox(page)).toBeFocused();
      await page.keyboard.type('Espiga');
      await page.getByRole('option', { name: new RegExp(NIT_CUSTOMER) }).click();
      await expect(notice).toHaveCount(0);
      await expect(page.getByTestId('counter-over-limit')).toHaveCount(0);
      await expect(page.getByTestId('counter-issue').getByRole('button')).toBeEnabled();
      await expect(page.getByTestId('counter-total')).toHaveText('Q 2,500.00');

      // The sales assistant holds `customer.create`: the request opens in a new tab and the ticket stays.
      await atTheLimit(sales);
      const request = sales.getByTestId('counter-request-customer');
      await expect(sales.getByTestId('counter-final-consumer')).toContainText('necesita la aprobación de otras personas');
      await expect(request).toHaveAttribute('target', '_blank');
      await expect(request).toHaveAttribute('rel', 'noopener');
      const opened = sales.context().waitForEvent('page');
      await request.click();
      const tab = await opened;
      await expect(tab.getByRole('dialog', { name: 'Nuevo cliente' })).toBeVisible();
      await tab.close();
      await expect(ticketRows(sales)).toHaveCount(1);
      expect(posted).toEqual([]);
    } finally {
      await closeOpenSessions(page);
      await closeOpenSessions(sales);
    }
  });
});
