import { type Browser, type Page, expect, test } from '@playwright/test';
import { headers, today } from './support/api';
import { CURRENT_YEAR, availabilityOf, ensureHintCell, overdrawingPrice, setBudgetable } from './support/budgets';
import { ConsoleErrors } from './support/console';
import { productByCode } from './support/inventory';
import { act, branchId, confirmDialog, finish, orderOf, supplierId, todayGT } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import {
  STOCK_BRANCH_CODE,
  STOCK_PRODUCT_CODE,
  createStockOrder,
  freshDte,
  invoiceOf,
  recordInvoice,
  voidAll
} from './support/supplier-invoices';
import { personPage } from './support/suppliers';

// Slice 12c stage 5 (written, not run in the stage's gate): a waiting supplier invoice and the revision of its order on screen.
// The accountant (contador@) records an invoice billing an approved order at Q4.50 above its price, so it waits for the
// authorisation of its difference (BR-PUR-009, BR-PAY-021); the logistics manager (logistica@, `supplier_invoice.approve`) rejects the difference (UC-PAY-013);
// the purchasing assistant (compras@) proposes the revision (UC-PUR-011) and the logistics manager (logistica@) authorises it
// (UC-PUR-013, level 2 in one step, R3); the accountant compares the invoice again and it posts (UC-PAY-014). Every spec leaves
// the data as it found it in `finally`: a waiting invoice is discarded, a posted one voided, a pending revision withdrawn and the
// order cancelled (orders and invoices are never deleted).

interface Team {
  readonly contador: Page;
  readonly finance: Page;
  readonly purchasing: Page;
  readonly reviewer: Page;
  readonly logistics: Page;
}

/** Q450.00 on the order; the invoice bills 6 units at Q454.50 per unit. */
const INVOICED_PRICE = 45_450;

// Every page of a test is watched: a waiting invoice has no entry yet, and a screen that read its number logged a TypeError
// while the test still passed (the list of invoices, 2026-12-08). Asserted after the test, so its clean-up has run.
let consoleErrors = new ConsoleErrors();
test.beforeEach(() => {
  consoleErrors = new ConsoleErrors();
});
test.afterEach(() => {
  expect(consoleErrors.messages, 'no error in the browser console').toEqual([]);
});

async function team(browser: Browser, contador: Page): Promise<Team> {
  return {
    contador: consoleErrors.watch(contador),
    finance: consoleErrors.watch(await personPage(browser, USERS.finance)),
    purchasing: consoleErrors.watch(await personPage(browser, USERS.purchasing)),
    reviewer: consoleErrors.watch(await personPage(browser, USERS.reviewer)),
    logistics: consoleErrors.watch(await personPage(browser, USERS.logistics))
  };
}

/** The approved stock order (Q6,900.00, level 2) and an invoice of 6 units of its line 1 above the order's price: it waits. */
async function waitingInvoice(people: Team): Promise<{ orderId: string; orderNumber: string; invoiceId: string; number: string }> {
  const order = await createStockOrder(people.purchasing);
  await act(people.purchasing, order.id, 'submit');
  await act(people.logistics, order.id, 'approve');
  const product = await productByCode(people.contador, STOCK_PRODUCT_CODE);
  const invoice = await recordInvoice(people.contador, {
    supplierId: await supplierId(people.contador),
    dteType: 'FACT',
    dteSeries: 'R',
    dteNumber: freshDte(),
    invoiceDate: todayGT(),
    branchId: await branchId(people.contador, STOCK_BRANCH_CODE),
    purchaseOrderId: order.id,
    vatCredit: true,
    lines: [{ kind: 'INVENTARIO', orderLineNo: 1, productId: product.id, quantity: 6_000, unitPrice: INVOICED_PRICE }]
  });
  expect(invoice.status).toBe('PENDIENTE_AUTORIZACION');
  return { orderId: order.id, orderNumber: order.number, invoiceId: invoice.id, number: invoice.number };
}

/** Posts an action of a waiting invoice (`reject-difference`, `discard`) with its current version. */
async function invoiceAct(page: Page, id: string, action: string, body?: Record<string, unknown>): Promise<void> {
  const current = await invoiceOf(page, id);
  const answer = await page.request.post(`/api/v1/supplier-invoices/${id}/${action}`, {
    ...(body ? { data: body } : {}),
    headers: await headers(page, { 'If-Match': `"${current.version}"` })
  });
  if (!answer.ok()) throw new Error(`${action} answered ${answer.status()}: ${await answer.text()}`);
}

/** Puts everything back: withdraws a pending revision, discards a waiting invoice or voids a posted one, cancels the order. */
async function cleanUp(people: Team, orderId: string | null, invoiceId: string | null): Promise<void> {
  if (orderId) {
    const order = await orderOf(people.purchasing, orderId);
    const pending = order.revisions?.find((revision) => revision.number === order.pendingRevision);
    if (pending) {
      await people.purchasing.request.post(`/api/v1/purchase-orders/${orderId}/revisions/${pending.number}/withdraw`, {
        headers: await headers(people.purchasing, { 'If-Match': `"${pending.version}"` })
      });
    }
  }
  if (invoiceId) {
    const invoice = await invoiceOf(people.contador, invoiceId);
    if (invoice.status === 'PENDIENTE_AUTORIZACION' || invoice.status === 'DIFERENCIA_RECHAZADA') {
      await invoiceAct(people.contador, invoiceId, 'discard', { reason: 'Limpieza de la prueba e2e' });
    } else {
      await voidAll(people.finance, [invoiceId]);
    }
  }
  await finish({ purchasing: people.purchasing, reviewer: people.reviewer, logistics: people.logistics }, orderId);
}

test.describe('UC-PAY-012..015 A waiting supplier invoice on screen', () => {
  test('TC-PAY-013-04 reject the difference on screen, then discard it', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const people = await team(browser, page);
    let orderId: string | null = null;
    let invoiceId: string | null = null;
    try {
      const waiting = await waitingInvoice(people);
      orderId = waiting.orderId;
      invoiceId = waiting.invoiceId;

      // The logistics manager sees the difference (Q450.00 ordered, Q454.50 invoiced) and rejects it.
      await people.logistics.goto(`/compras/facturas/${waiting.invoiceId}`);
      await expect(people.logistics.getByTestId('invoice-status')).toHaveText('Por autorizar');
      const section = people.logistics.getByTestId('invoice-differences');
      await expect(section.getByRole('heading', { name: 'Diferencias con la orden' })).toBeVisible();
      const row = section.getByTestId('difference-lines').locator('tr[data-kind="PRICE"]');
      await expect(row.getByTestId('ordered-price')).toContainText('450.00');
      await expect(row.getByTestId('invoiced-price')).toContainText('454.50');
      await section.getByTestId('reject-difference').click();
      await confirmDialog(people.logistics, 'Rechazar diferencia', 'El proveedor cotizó Q450.00');
      await expect(people.logistics.getByText('Se rechazó la diferencia. Compras debe revisar la orden.')).toBeVisible();
      await expect(people.logistics.getByTestId('invoice-status')).toHaveText('Diferencia rechazada');

      // The recorder may not authorise nor reject; after the rejection the accountant may compare or discard. It discards.
      await page.goto(`/compras/facturas/${waiting.invoiceId}`);
      await expect(page.getByTestId('authorize-invoice')).toHaveCount(0);
      await expect(page.getByTestId('compare-invoice')).toBeVisible();
      await page.getByTestId('discard-invoice').click();
      await confirmDialog(page, 'Descartar', 'Se registrará de nuevo');
      await expect(page.getByText(`Se descartó la factura ${waiting.number}.`)).toBeVisible();
      await expect(page.getByTestId('invoice-status')).toHaveText('Descartada');
      await expect(page.getByTestId('discarded-note')).toContainText('Se registrará de nuevo');
    } finally {
      await cleanUp(people, orderId, invoiceId);
    }
  });

  test('TC-PAY-012-08 authorise on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const people = await team(browser, page);
    let orderId: string | null = null;
    let invoiceId: string | null = null;
    try {
      const waiting = await waitingInvoice(people);
      orderId = waiting.orderId;
      invoiceId = waiting.invoiceId;

      // The accountant who recorded it holds no `supplier_invoice.approve`: no "Autorizar" (the API decides, BR-PAY-022).
      await page.goto(`/compras/facturas/${waiting.invoiceId}`);
      await expect(page.getByTestId('authorize-invoice')).toHaveCount(0);

      await people.logistics.goto(`/compras/facturas/${waiting.invoiceId}`);
      await people.logistics.getByTestId('authorize-invoice').click();
      await confirmDialog(people.logistics, 'Autorizar');
      await expect(
        people.logistics.getByText(new RegExp(`Se autorizó y contabilizó la factura ${waiting.number} con la partida`))
      ).toBeVisible();
      await expect(people.logistics.getByTestId('invoice-status')).toHaveText('Contabilizada');
      await expect(people.logistics.getByTestId('invoice-differences')).toHaveCount(0);
    } finally {
      await cleanUp(people, orderId, invoiceId);
    }
  });
});

test.describe('UC-PUR-011..013 The revision of an order on screen', () => {
  test('TC-PUR-011-01 TC-PUR-013-01 TC-PAY-014-08 propose, authorise, and the invoice compared again posts', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const people = await team(browser, page);
    let orderId: string | null = null;
    let invoiceId: string | null = null;
    try {
      const waiting = await waitingInvoice(people);
      orderId = waiting.orderId;
      invoiceId = waiting.invoiceId;
      await invoiceAct(people.logistics, waiting.invoiceId, 'reject-difference', { reason: 'El proveedor subió el precio' });

      // TC-PUR-011-01: the purchasing assistant proposes Q454.50 for line 1, from the rejected invoice.
      const purchasing = people.purchasing;
      await purchasing.goto(`/compras/ordenes/${waiting.orderId}`);
      const revisions = purchasing.getByTestId('order-revisions');
      await expect(revisions.getByRole('heading', { name: 'Modificaciones' })).toBeVisible();
      await expect(purchasing.getByTestId('order-lines').getByTestId('line-held').first()).toBeVisible();
      await revisions.getByTestId('propose-revision').click();
      const dialog = purchasing.getByRole('dialog');
      await expect(dialog.getByRole('heading', { name: `Proponer modificación de la orden ${waiting.orderNumber}` })).toBeVisible();
      await dialog.locator('tr[data-line="1"]').getByTestId('revision-line-price').getByRole('textbox').fill('454.50');
      await dialog.getByTestId('revision-reason').getByRole('textbox').fill('El proveedor subió el precio');
      await expect(dialog.getByTestId('revision-total')).toContainText('líneas cambiadas: 1');
      await dialog.getByTestId('confirm-revision').click();
      await expect(dialog).toHaveCount(0);
      await expect(purchasing.getByText('Se propuso la modificación 1; espera su aprobación.')).toBeVisible();
      const revision = revisions.locator('[data-revision="1"]');
      await expect(revision.getByTestId('revision-status')).toHaveText('Pendiente de revisión');
      await expect(revisions.getByTestId('revision-held')).toBeVisible();
      // The order's lines are unchanged until the revision is approved.
      await expect(purchasing.getByTestId('order-lines').locator('tr[data-line="1"]')).toContainText('450.00');

      // While it is pending, the invoice is held: "Comparar con la orden" is disabled (user decision 2026-12-07 (a)).
      await page.goto(`/compras/facturas/${waiting.invoiceId}`);
      await expect(page.getByTestId('waiting-revision')).toBeVisible();
      await expect(page.getByTestId('compare-invoice').getByRole('button')).toBeDisabled();

      // TC-PUR-013-01: the logistics manager authorises it; the order's line 1 shows the revised price.
      await people.logistics.goto(`/compras/ordenes/${waiting.orderId}`);
      await people.logistics.getByTestId('order-revisions').locator('[data-revision="1"]').getByTestId('revision-approve').click();
      await confirmDialog(people.logistics, 'Autorizar');
      await expect(people.logistics.getByText('Se autorizó la modificación 1; la orden quedó corregida.')).toBeVisible();
      await expect(people.logistics.getByTestId('order-lines').locator('tr[data-line="1"]')).toContainText('454.50');

      // TC-PAY-014-08: the accountant compares the invoice again; it now matches the order and posts.
      await page.reload();
      await page.getByTestId('compare-invoice').click();
      await confirmDialog(page, 'Comparar con la orden');
      await expect(page.getByText(new RegExp(`Se contabilizó la factura ${waiting.number} con la partida`))).toBeVisible();
      await expect(page.getByTestId('invoice-status')).toHaveText('Contabilizada');
    } finally {
      await cleanUp(people, orderId, invoiceId);
    }
  });

  test('TC-PUR-001-09 the tray "Modificaciones por aprobar"', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const people = await team(browser, page);
    let orderId: string | null = null;
    let invoiceId: string | null = null;
    try {
      const waiting = await waitingInvoice(people);
      orderId = waiting.orderId;
      invoiceId = waiting.invoiceId;
      await invoiceAct(people.logistics, waiting.invoiceId, 'reject-difference', { reason: 'El proveedor subió el precio' });
      const order = await orderOf(people.purchasing, waiting.orderId);
      const proposal = await people.purchasing.request.post(`/api/v1/purchase-orders/${waiting.orderId}/revisions`, {
        data: { invoiceId: waiting.invoiceId, reason: 'Precio nuevo', lines: [{ lineNo: 1, quantity: 12_000, unitPrice: INVOICED_PRICE }] },
        headers: await headers(people.purchasing, { 'If-Match': `"${order.version}"` })
      });
      expect(proposal.status()).toBe(201);

      await people.logistics.goto('/compras/ordenes?bandeja=revisiones');
      await expect(people.logistics.getByRole('heading', { name: 'Órdenes de compra', level: 1 })).toBeVisible();
      await expect(people.logistics.locator(`tr[data-number="${waiting.orderNumber}"]`)).toHaveCount(1);
    } finally {
      await cleanUp(people, orderId, invoiceId);
    }
  });
});

test.describe('UC-REP-004 The waiting invoice and the revision on "Por atender"', () => {
  test('TC-REP-004-11 the logistics manager is sent to both from "Por atender"', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const people = await team(browser, page);
    let orderId: string | null = null;
    let invoiceId: string | null = null;
    const logistics = people.logistics;
    const pending = async (kind: string): Promise<{ count: number; waiting: number | null } | undefined> => {
      const answer = (await (await logistics.request.get('/api/v1/reports/pending')).json()) as {
        lines: { kind: string; count: number; waiting: number | null }[];
      };
      return answer.lines.find((line) => line.kind === kind);
    };
    try {
      const waiting = await waitingInvoice(people);
      orderId = waiting.orderId;
      invoiceId = waiting.invoiceId;

      // The invoice waits for the authorisation of its difference: the card counts it and opens the list of invoices waiting.
      const invoices = await pending('SUPPLIER_INVOICE_AUTHORIZATION');
      expect(invoices?.count ?? 0).toBeGreaterThanOrEqual(1);
      await logistics.goto('/por-atender');
      const card = logistics.getByTestId('pending');
      const invoiceLine = card.locator('li[data-kind="SUPPLIER_INVOICE_AUTHORIZATION"]');
      await expect(invoiceLine.getByTestId('pending-link')).toHaveText('Facturas de proveedor por autorizar');
      await expect(invoiceLine.getByTestId('pending-count')).toHaveText(String(invoices!.count));
      await invoiceLine.getByTestId('pending-link').click();
      await expect(logistics).toHaveURL(/\/compras\/facturas\?estado=PENDIENTE_AUTORIZACION/);
      await expect(logistics.getByText(waiting.number)).toBeVisible();
      // A waiting invoice has no entry yet: its row shows a dash where the entry goes.
      await expect(logistics.locator(`tr[data-number="${waiting.number}"]`).getByTestId('entry-none')).toHaveText('—');

      // Rejected, the purchasing assistant proposes a revision (level 2: the logistics manager's single step, R3).
      await invoiceAct(logistics, waiting.invoiceId, 'reject-difference', { reason: 'El proveedor subió el precio' });
      const order = (await (await people.purchasing.request.get(`/api/v1/purchase-orders/${waiting.orderId}`)).json()) as {
        version: number;
        lines: { quantity: number }[];
      };
      const proposed = await people.purchasing.request.post(`/api/v1/purchase-orders/${waiting.orderId}/revisions`, {
        data: {
          invoiceId: waiting.invoiceId,
          reason: 'El proveedor subió el precio',
          lines: [{ lineNo: 1, quantity: order.lines[0].quantity, unitPrice: INVOICED_PRICE }]
        },
        headers: await headers(people.purchasing, { 'If-Match': `"${order.version}"` })
      });
      expect(proposed.status()).toBe(201);
      const revisions = await pending('PURCHASE_ORDER_REVISION');
      expect(revisions?.count ?? 0).toBeGreaterThanOrEqual(1);
      await logistics.goto('/por-atender');
      const revisionLine = card.locator('li[data-kind="PURCHASE_ORDER_REVISION"]');
      await expect(revisionLine.getByTestId('pending-link')).toHaveText('Modificaciones de órdenes por aprobar');
      await expect(revisionLine.getByTestId('pending-count')).toHaveText(String(revisions!.count));
      await revisionLine.getByTestId('pending-link').click();
      await expect(logistics).toHaveURL(/\/compras\/ordenes\?bandeja=revisiones/);
      await expect(logistics.getByText(waiting.orderNumber)).toBeVisible();
    } finally {
      await cleanUp(people, orderId, invoiceId);
    }
  });
});

test.describe('V270 T-BUD B3 The budget hint on a revision of an order', () => {
  // Several people sign in and the cell is read through the API besides the screen: more than the default 30 s.
  test.setTimeout(90_000);
  test.beforeAll(async ({ browser }) => {
    await setBudgetable(browser, true);
    await ensureHintCell(browser, CURRENT_YEAR);
  });
  test.afterAll(async ({ browser }) => {
    await setBudgetable(browser, false);
  });

  test('TC-PUR-011-10 a line whose price rises past what the cell has left shows the warning in the dialog', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const people = await team(browser, page);
    let orderId: string | null = null;
    let invoiceId: string | null = null;
    try {
      // A revision is proposed from a rejected difference (BR-PUR-010), as in TC-PUR-011-01.
      const waiting = await waitingInvoice(people);
      orderId = waiting.orderId;
      invoiceId = waiting.invoiceId;
      await invoiceAct(people.logistics, waiting.invoiceId, 'reject-difference', { reason: 'El proveedor subió el precio' });
      const left = await availabilityOf(people.purchasing, CURRENT_YEAR, Number(today().slice(5, 7)));
      expect(left.accountBudgeted).toBe(true);

      const purchasing = people.purchasing;
      await purchasing.goto(`/compras/ordenes/${waiting.orderId}`);
      await purchasing.getByTestId('order-revisions').getByTestId('propose-revision').click();
      const dialog = purchasing.getByRole('dialog');
      // Line 2 is the Gasto line of Q1,500.00 on "Papelería y útiles": the hint is on its whole revised base, less what posted invoices billed (UC-PUR-011 A2, UC-REP-040 A6).
      const row = dialog.locator('tr[data-line="2"]');
      await row
        .getByTestId('revision-line-price')
        .getByRole('textbox')
        .fill(String(1_500 + overdrawingPrice(left.available)));
      await expect(row.getByTestId('budget-hint')).toHaveAttribute('data-warning', 'OVERDRAWN');
      await expect(row.getByTestId('budget-warning')).toContainText('Superaría el disponible del presupuesto');
      // Line 1 holds stock: no account, no hint.
      await expect(dialog.locator('tr[data-line="1"]').getByTestId('budget-hint')).toHaveCount(0);
      await purchasing.keyboard.press('Escape');
      await expect(dialog).toHaveCount(0);
    } finally {
      await cleanUp(people, orderId, invoiceId);
    }
  });
});
