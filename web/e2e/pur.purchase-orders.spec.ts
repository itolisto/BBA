import { type Browser, type Page, expect, test } from '@playwright/test';
import { today } from './support/api';
import { CURRENT_YEAR, availabilityOf, ensureHintCell, overdrawingPrice, setBudgetable } from './support/budgets';
import { createProduct, freshCode, productByCode } from './support/inventory';
import {
  BRANCH,
  PRODUCT_CODE,
  SUPPLIER,
  type People,
  act,
  confirmDialog,
  createOrder,
  finish,
  orderOf,
  pick,
  supplierId,
  todayGT,
  branchId
} from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';
import { freshDte, recordInvoice, voidInvoice } from './support/supplier-invoices';

// The orders are made in the first demo company, from its seeded active supplier, branch and product, by its purchasing assistant
// (compras@), reviewer (revisor@) and logistics manager (logistica@): three people, as segregation of duties needs (BR-APR-002).
// An order is never deleted: each spec leaves what it made rejected or cancelled in `finally` (support/purchase-orders.ts, `finish`).

async function people(page: Page, browser: Browser, ...more: (keyof People)[]): Promise<Partial<People>> {
  await signIn(page, USERS.purchasing);
  const all: Partial<People> = { purchasing: page };
  const emails: Record<keyof People, string> = {
    purchasing: USERS.purchasing,
    reviewer: USERS.reviewer,
    logistics: USERS.logistics,
    admin: USERS.admin
  };
  for (const role of more) all[role] = await personPage(browser, emails[role]);
  return all;
}

const status = (page: Page) => page.getByTestId('order-status');

test.describe('UC-PUR-001 List purchase orders', () => {
  test('TC-PUR-001-01 list on screen', async ({ page, browser }) => {
    const team = await people(page, browser);
    let id: string | null = null;
    try {
      const order = await createOrder(page, 1);
      id = order.id;
      await openMenuEntry(page, 'purchase-orders');
      await expect(page.getByRole('heading', { name: 'Órdenes de compra', level: 1 })).toBeVisible();
      await page.getByTestId('status-chips').getByRole('button', { name: 'Borrador' }).click();
      await expect(page).toHaveURL(/estado=BORRADOR/);
      await page.getByTestId('number-search').getByRole('searchbox').fill(order.number);
      await expect(page).toHaveURL(new RegExp(`q=${order.number}`));
      const row = page.getByTestId('orders').locator(`tbody tr[data-number="${order.number}"]`);
      await expect(row).toHaveCount(1);
      await expect(page.getByTestId('orders').locator('tbody tr')).toHaveCount(1);
      await expect(row.getByTestId('order-status')).toHaveText('Borrador');
      await expect(row).toContainText(SUPPLIER);
      await expect(row.getByTestId('order-total')).toHaveText('450.00');
      await expect(row.getByTestId('order-level')).toHaveText('1');

      await row.getByTestId('order-link').click();
      await expect(page).toHaveURL(new RegExp(`/compras/ordenes/${order.id}$`));
      await expect(page.getByRole('heading', { name: order.number, level: 1 })).toBeVisible();

      // The auditor reads the list (purchase_order.read) but may not create an order.
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto('/compras/ordenes');
      await expect(auditor.getByRole('heading', { name: 'Órdenes de compra', level: 1 })).toBeVisible();
      await expect(auditor.getByTestId('orders').locator(`tbody tr[data-number="${order.number}"]`)).toHaveCount(1);
      await expect(auditor.getByTestId('new-order')).toHaveCount(0);
    } finally {
      await finish(team, id);
    }
  });
});

test.describe('UC-PUR-002 See a purchase order and its approval', () => {
  test('TC-PUR-002-01 order page with its actions', async ({ page, browser }) => {
    const team = await people(page, browser, 'reviewer', 'logistics');
    let id: string | null = null;
    try {
      const order = await createOrder(page, 2);
      id = order.id;
      await act(page, order.id, 'submit');
      await page.goto(`/compras/ordenes/${order.id}`);
      await expect(status(page)).toHaveText('Pendiente de revisión');
      await expect(page.getByTestId('order-data')).toContainText(SUPPLIER);
      await expect(page.getByTestId('order-data')).toContainText(BRANCH);
      const lines = page.getByTestId('order-lines');
      await expect(lines.locator('tbody tr')).toHaveCount(2);
      await expect(lines.locator('tr[data-line="1"]').getByTestId('line-amount')).toHaveText('5,400.00');
      await expect(lines.locator('tr[data-line="2"]').getByTestId('line-amount')).toHaveText('1,500.00');
      await expect(lines.locator('tfoot')).toContainText('Total (IVA incluido)');
      await expect(page.getByTestId('order-total')).toHaveText('Q 6,900.00');
      await expect(page.getByTestId('order-level')).toContainText('Nivel 2');
      // R3: a level-2 order takes one step, its authorisation.
      const timeline = page.getByTestId('timeline');
      await expect(timeline.locator('li')).toHaveCount(2);
      await expect(timeline.locator('li[data-step="1"]')).toHaveAttribute('data-state', 'done');
      await expect(timeline.locator('li[data-step="1"]')).toContainText('Compras Demo');
      await expect(timeline.locator('li[data-step="2"]')).toHaveAttribute('data-state', 'current');
      await expect(timeline.locator('li[data-step="2"]')).toContainText('Espera la autorización del gerente de logística');
      // The assistant submitted it: no review, and a pending order cannot be changed.
      await expect(page.getByTestId('review')).toHaveCount(0);
      await expect(page.getByTestId('edit')).toHaveCount(0);

      const reviewer = team.reviewer!;
      await reviewer.goto(`/compras/ordenes/${order.id}`);
      await expect(reviewer.getByTestId('order-actions')).toHaveCount(0);

      const logistics = team.logistics!;
      await logistics.goto(`/compras/ordenes/${order.id}`);
      await expect(logistics.getByTestId('approve').getByRole('button')).toBeEnabled();
      await expect(logistics.getByTestId('reject').getByRole('button')).toBeEnabled();
      await expect(logistics.getByTestId('review')).toHaveCount(0);
      await expect(logistics.getByTestId('edit')).toHaveCount(0);
    } finally {
      await finish(team, id);
    }
  });

  test('TC-PUR-002-05 read only for a reader', async ({ page, browser }) => {
    const team = await people(page, browser, 'reviewer');
    let id: string | null = null;
    try {
      const order = await createOrder(page, 1);
      id = order.id;
      await act(page, order.id, 'submit');
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto(`/compras/ordenes/${order.id}`);
      await expect(status(auditor)).toHaveText('Pendiente de revisión');
      await expect(auditor.getByTestId('order-data')).toContainText(SUPPLIER);
      await expect(auditor.getByTestId('timeline').locator('li[data-step="1"]')).toContainText('Compras Demo');
      await expect(auditor.getByTestId('order-actions')).toHaveCount(0);
      for (const action of ['edit', 'submit', 'review', 'approve', 'reject', 'cancel']) {
        await expect(auditor.getByTestId(action)).toHaveCount(0);
      }
    } finally {
      await finish(team, id);
    }
  });
});

test.describe('UC-PUR-003 Create a purchase order as a draft', () => {
  test('TC-PUR-003-01 new order page with lines', async ({ page, browser }) => {
    const team = await people(page, browser);
    let id: string | null = null;
    try {
      const product = await productByCode(page, PRODUCT_CODE);
      await page.goto('/compras/ordenes');
      await page.getByTestId('new-order').click();
      await expect(page.getByRole('heading', { name: 'Nueva orden de compra', level: 1 })).toBeVisible();
      await pick(page, page, 'Proveedor', SUPPLIER);
      await expect(page.getByTestId('order-supplier')).toContainText('días de crédito');
      await pick(page, page, 'Sucursal', BRANCH);

      const first = page.locator('tr[data-line="1"]');
      await pick(page, first, 'Artículo', product.name);
      await first.getByTestId('line-quantity').getByRole('textbox').fill('12');
      await first.getByTestId('line-price').getByRole('textbox').fill('450');
      await expect(first.getByTestId('line-amount')).toHaveText('5,400.00');

      await page.getByTestId('add-line').click();
      const second = page.locator('tr[data-line="2"]');
      // Changing a line's kind clears what it held (UC-PUR-003 A2).
      await pick(page, second, 'Artículo', product.name);
      await second.getByTestId('line-kind').locator('mat-form-field').click();
      await page.getByRole('option', { name: 'Gasto o servicio', exact: true }).click();
      await expect(second.getByTestId('line-product')).toHaveCount(0);
      await expect(second.getByTestId('line-description').getByRole('textbox')).toHaveValue('');
      await second.getByTestId('line-description').getByRole('textbox').fill('Servicio de fumigación de bodega');
      // V270 T-BUD B3 (BR-PUR-026): a Gasto line names its account.
      await pick(page, second, 'Cuenta', '612010109');
      await second.getByTestId('line-quantity').getByRole('textbox').fill('1');
      await second.getByTestId('line-price').getByRole('textbox').fill('1500');
      await second.getByTestId('line-price').getByRole('textbox').blur();

      await expect(page.getByTestId('form-total')).toHaveText('Q 6,900.00');
      await expect(page.getByTestId('form-summary')).toContainText('Nivel 2');
      await expect(page.getByTestId('quote-warning')).toBeVisible();

      await page.getByTestId('save-draft').click();
      await expect(page.getByText(/Se guardó el borrador OC-\d{4}-\d{6}\./)).toBeVisible();
      await expect(page).toHaveURL(/\/compras\/ordenes\/[0-9a-f-]{36}$/);
      id = page.url().split('/').pop()!;
      await expect(status(page)).toHaveText('Borrador');
      await expect(page.getByTestId('order-lines').locator('tbody tr')).toHaveCount(2);
      await expect(page.getByTestId('order-total')).toHaveText('Q 6,900.00');
    } finally {
      await finish(team, id);
    }
  });
});

test.describe('Slice 12c The presentation of a purchase line', () => {
  test('TC-PUR-003-11 a line in boxes, and in units', async ({ page, browser }) => {
    const team = await people(page, browser, 'admin');
    // A new good of its own, bought in boxes of 24 (BR-INV-016), so no other spec's product changes its card.
    const code = freshCode();
    const product = await createProduct(team.admin!, {
      code,
      name: `En caja ${code}`,
      purchasePresentation: 'CAJA',
      unitsPerPresentation: 24
    });
    let id: string | null = null;
    try {
      await page.goto('/compras/ordenes/nueva');
      await pick(page, page, 'Proveedor', SUPPLIER);
      await pick(page, page, 'Sucursal', BRANCH);
      const line = page.locator('tr[data-line="1"]');
      await pick(page, line, 'Artículo', product.name);
      await line.getByTestId('line-quantity').getByRole('textbox').fill('2');
      // BR-PUR-008: the line is in the card's presentation, and says the units it gives.
      await expect(line.getByTestId('line-quantity')).toContainText('Caja de 24 · 48 unidades');
      await line.getByTestId('line-in-units').getByRole('switch').click();
      await expect(line.getByTestId('line-quantity')).toContainText('En unidades sueltas.');
      await line.getByTestId('line-in-units').getByRole('switch').click();
      await line.getByTestId('line-price').getByRole('textbox').fill('240');
      await expect(line.getByTestId('line-amount')).toHaveText('480.00');

      await page.getByTestId('save-draft').click();
      await expect(page.getByText(/Se guardó el borrador OC-\d{4}-\d{6}\./)).toBeVisible();
      id = page.url().split('/').pop()!;
      await expect(page.getByTestId('order-lines').getByTestId('line-quantity')).toContainText('2 Caja de 24 · 48');
      await expect(page.getByTestId('order-total')).toHaveText('Q 480.00');
    } finally {
      await finish(team, id);
    }
  });
});

test.describe('Slice 12h A purchase order line proposes its price', () => {
  test('TC-PUR-032-07 the line proposes the last purchase, and a typed price stays', async ({ page, browser }) => {
    const team = await people(page, browser, 'admin');
    const accountant = await personPage(browser, USERS.contador);
    // A good of its own, bought once at Q100.00 net a unit (Q112.00 with IVA credited), so no other spec's purchases change.
    const code = freshCode();
    const product = await createProduct(team.admin!, { code, name: `Con compra ${code}` });
    const invoice = await recordInvoice(accountant, {
      supplierId: await supplierId(accountant),
      dteType: 'FACT',
      dteSeries: 'A',
      dteNumber: freshDte(),
      invoiceDate: todayGT(),
      branchId: await branchId(accountant),
      vatCredit: true,
      lines: [{ kind: 'INVENTARIO', productId: product.id, quantity: 2_000, unitPrice: 11_200 }]
    });
    let id: string | null = null;
    try {
      await page.goto('/compras/ordenes/nueva');
      await pick(page, page, 'Proveedor', SUPPLIER);
      await pick(page, page, 'Sucursal', BRANCH);
      const line = page.locator('tr[data-line="1"]');
      await pick(page, line, 'Artículo', product.name);
      // BR-PUR-023: the last net purchase, in the line's unit, with the supplier's IVA added; it is a suggestion in the price field.
      await expect(line.getByTestId('line-reference')).toContainText('Costo de referencia sin IVA: Q 100.00 por unidad');
      await expect(line.getByTestId('line-price').getByRole('textbox')).toHaveValue('112.00');
      await expect(line.getByTestId('line-proposed')).toBeVisible();
      // Typing over it keeps the typed price: the proposal is gone from the line.
      await line.getByTestId('line-price').getByRole('textbox').fill('115');
      await line.getByTestId('line-price').getByRole('textbox').blur();
      await expect(line.getByTestId('line-proposed')).toHaveCount(0);
      await line.getByTestId('line-quantity').getByRole('textbox').fill('3');
      await expect(line.getByTestId('line-amount')).toHaveText('345.00');
      await page.getByTestId('save-draft').click();
      await expect(page.getByText(/Se guardó el borrador OC-\d{4}-\d{6}\./)).toBeVisible();
      id = page.url().split('/').pop()!;
      await expect(page.getByTestId('order-total')).toHaveText('Q 345.00');
    } finally {
      await finish(team, id);
      await voidInvoice(await personPage(browser, USERS.finance), invoice.id);
    }
  });
});

test.describe('UC-PUR-004 Change a draft', () => {
  test('TC-PUR-004-01 edit a draft on screen', async ({ page, browser }) => {
    const team = await people(page, browser);
    let id: string | null = null;
    try {
      const order = await createOrder(page, 2);
      id = order.id;
      await page.goto(`/compras/ordenes/${order.id}`);
      await page.getByTestId('edit').click();
      await expect(page).toHaveURL(new RegExp(`/compras/ordenes/${order.id}/editar$`));
      await expect(page.getByRole('heading', { name: `Editar la orden ${order.number}`, level: 1 })).toBeVisible();
      await expect(page.locator('tr[data-line]')).toHaveCount(2);
      await page.locator('tr[data-line="2"]').getByTestId('remove-line').click();
      await expect(page.locator('tr[data-line]')).toHaveCount(1);
      const price = page.locator('tr[data-line="1"]').getByTestId('line-price').getByRole('textbox');
      await price.fill('400');
      await price.blur();
      // 12 at Q400.00 is Q4,800.00: the level follows the total down to 1.
      await expect(page.getByTestId('form-total')).toHaveText('Q 4,800.00');
      await expect(page.getByTestId('form-summary')).toContainText('Nivel 1');
      await page.getByTestId('save-draft').click();
      await expect(page.getByText(`Se guardó el borrador ${order.number}.`)).toBeVisible();
      await expect(page).toHaveURL(new RegExp(`/compras/ordenes/${order.id}$`));
      await expect(page.getByTestId('order-lines').locator('tbody tr')).toHaveCount(1);
      await expect(page.getByTestId('order-total')).toHaveText('Q 4,800.00');
      await expect(page.getByTestId('order-level')).toContainText('Nivel 1');
    } finally {
      await finish(team, id);
    }
  });
});

test.describe('UC-PUR-005 Submit a draft for approval', () => {
  test('TC-PUR-005-01 submit on screen', async ({ page, browser }) => {
    const team = await people(page, browser, 'reviewer');
    let id: string | null = null;
    try {
      const order = await createOrder(page, 1, null);
      id = order.id;
      await page.goto(`/compras/ordenes/${order.id}`);
      await expect(status(page)).toHaveText('Borrador');
      await page.getByTestId('submit').click();
      await expect(page.getByRole('dialog')).toContainText('Nivel 1');
      await confirmDialog(page, 'Enviar a revisión');
      await expect(page.getByText('Se envió la orden a revisión.')).toBeVisible();
      await expect(status(page)).toHaveText('Pendiente de revisión');
      const capture = page.getByTestId('timeline').locator('li[data-step="1"]');
      await expect(capture).toHaveAttribute('data-state', 'done');
      await expect(capture).toContainText('Compras Demo');
      await expect(page.getByTestId('edit')).toHaveCount(0);
      await expect(page.getByTestId('submit')).toHaveCount(0);
    } finally {
      await finish(team, id);
    }
  });
});

test.describe('UC-PUR-006 Review a purchase order', () => {
  test('TC-PUR-006-01 level 1 approved by the review on screen', async ({ page, browser }) => {
    const team = await people(page, browser, 'reviewer');
    let id: string | null = null;
    try {
      const order = await createOrder(page, 1);
      id = order.id;
      await act(page, order.id, 'submit');
      const reviewer = team.reviewer!;
      await reviewer.goto('/compras/ordenes');
      await reviewer.getByTestId('tray-chips').getByRole('button', { name: 'Por revisar' }).click();
      await expect(reviewer).toHaveURL(/bandeja=revisar/);
      await reviewer.getByTestId('orders').locator(`tbody tr[data-number="${order.number}"]`).getByTestId('order-link').click();
      await reviewer.getByTestId('review').click();
      await expect(reviewer.getByRole('dialog')).toContainText('Con su revisión la orden queda aprobada.');
      await confirmDialog(reviewer, 'Revisar');
      await expect(reviewer.getByText('Se aprobó la orden.')).toBeVisible();
      await expect(status(reviewer)).toHaveText('Aprobada');
      const timeline = reviewer.getByTestId('timeline');
      await expect(timeline.locator('li')).toHaveCount(2);
      await expect(timeline.locator('li[data-step="2"]')).toHaveAttribute('data-state', 'done');
      await expect(timeline.locator('li[data-step="2"]')).toContainText('Revisor Demo');
      await expect(reviewer.getByTestId('approve')).toHaveCount(0);
    } finally {
      await finish(team, id);
    }
  });
});

test.describe('UC-PUR-007 Authorise a purchase order', () => {
  test('TC-PUR-007-01 full flow on screen: draft, submit, authorise (R3: level 2 in one step)', async ({ page, browser }) => {
    const team = await people(page, browser, 'reviewer', 'logistics');
    const reviewer = team.reviewer!;
    const logistics = team.logistics!;
    let id: string | null = null;
    try {
      await page.goto('/compras/ordenes/nueva');
      await pick(page, page, 'Proveedor', SUPPLIER);
      await pick(page, page, 'Sucursal', BRANCH);
      await page.getByTestId('quote-reference').getByRole('textbox').fill('COT-4587 / 2026');
      const line = page.locator('tr[data-line="1"]');
      await line.getByTestId('line-kind').locator('mat-form-field').click();
      await page.getByRole('option', { name: 'Gasto o servicio', exact: true }).click();
      await line.getByTestId('line-description').getByRole('textbox').fill('Mantenimiento de aire acondicionado');
      await pick(page, line, 'Cuenta', '612010109');
      await line.getByTestId('line-quantity').getByRole('textbox').fill('2');
      await line.getByTestId('line-price').getByRole('textbox').fill('3500');
      await line.getByTestId('line-price').getByRole('textbox').blur();
      await expect(page.getByTestId('form-summary')).toContainText('Nivel 2');
      await expect(page.getByTestId('quote-warning')).toHaveCount(0);
      await page.getByTestId('save-submit').click();
      await expect(page.getByText(/Se envió la orden OC-\d{4}-\d{6} a revisión\./)).toBeVisible();
      await expect(page).toHaveURL(/\/compras\/ordenes\/[0-9a-f-]{36}$/);
      id = page.url().split('/').pop()!;
      const order = await orderOf(page, id);
      await expect(status(page)).toHaveText('Pendiente de revisión');
      await expect(page.getByTestId('review')).toHaveCount(0);
      await expect(page.getByTestId('order-actions')).toHaveCount(0);

      // R3: a level-2 order's single step is the authorisation's, so it is not in the reviewer's tray and has no review.
      await reviewer.goto('/compras/ordenes?bandeja=revisar');
      await expect(reviewer.getByTestId('orders').locator(`tbody tr[data-number="${order.number}"]`)).toHaveCount(0);
      await reviewer.goto(`/compras/ordenes/${id}`);
      await expect(status(reviewer)).toHaveText('Pendiente de revisión');
      await expect(reviewer.getByTestId('review')).toHaveCount(0);
      await expect(reviewer.getByTestId('approve')).toHaveCount(0);

      await logistics.goto('/compras/ordenes');
      await logistics.getByTestId('tray-chips').getByRole('button', { name: 'Por autorizar' }).click();
      await expect(logistics).toHaveURL(/bandeja=autorizar/);
      await logistics.getByTestId('orders').locator(`tbody tr[data-number="${order.number}"]`).getByTestId('order-link').click();
      await expect(status(logistics)).toHaveText('Pendiente de revisión');
      await logistics.getByTestId('approve').click();
      await expect(logistics.getByRole('dialog')).toContainText('Q 7,000.00');
      await confirmDialog(logistics, 'Autorizar');
      await expect(logistics.getByText('Se autorizó la orden.')).toBeVisible();
      await expect(status(logistics)).toHaveText('Aprobada');
      const timeline = logistics.getByTestId('timeline');
      await expect(timeline.locator('li')).toHaveCount(2);
      await expect(timeline.locator('li[data-step="1"]')).toContainText('Compras Demo');
      await expect(timeline.locator('li[data-step="2"]')).toContainText('Autorización');
      await expect(timeline.locator('li[data-step="2"]')).toContainText('Logística Demo');
      await expect(timeline.locator('li[data-state="done"]')).toHaveCount(2);
    } finally {
      await finish(team, id);
    }
  });

  test('TC-PUR-007-02 level 3 needs management on screen', async ({ page, browser }) => {
    const team = await people(page, browser, 'reviewer', 'logistics', 'admin');
    let id: string | null = null;
    try {
      const order = await createOrder(page, 3);
      id = order.id;
      await act(page, order.id, 'submit');
      await act(team.reviewer!, order.id, 'review');

      const logistics = team.logistics!;
      await logistics.goto(`/compras/ordenes/${order.id}`);
      await expect(status(logistics)).toHaveText('Pendiente de autorización');
      await expect(logistics.getByTestId('order-level')).toContainText('Nivel 3');
      await expect(logistics.getByTestId('approve').getByRole('button')).toBeDisabled();
      await expect(logistics.getByTestId('barred')).toContainText('Requiere autorización de Dirección.');

      const admin = team.admin!;
      await admin.goto(`/compras/ordenes/${order.id}`);
      await admin.getByTestId('approve').click();
      await confirmDialog(admin, 'Autorizar');
      await expect(admin.getByText('Se autorizó la orden.')).toBeVisible();
      await expect(status(admin)).toHaveText('Aprobada');
    } finally {
      await finish(team, id);
    }
  });
});

test.describe('UC-PUR-008 Reject a purchase order', () => {
  test('TC-PUR-008-01 reject on screen', async ({ page, browser }) => {
    const team = await people(page, browser, 'reviewer');
    let id: string | null = null;
    const reason = 'El precio cotizado supera el de la última compra; solicitar otra cotización.';
    try {
      const order = await createOrder(page, 1);
      id = order.id;
      await act(page, order.id, 'submit');
      const reviewer = team.reviewer!;
      await reviewer.goto(`/compras/ordenes/${order.id}`);
      await reviewer.getByTestId('reject').click();
      await expect(reviewer.getByRole('dialog').getByRole('button', { name: 'Rechazar', exact: true })).toBeDisabled();
      await confirmDialog(reviewer, 'Rechazar', reason);
      await expect(reviewer.getByText('Se rechazó la orden.')).toBeVisible();
      await expect(status(reviewer)).toHaveText('Rechazada');
      await expect(reviewer.getByTestId('rejection')).toContainText(reason);
      await expect(reviewer.getByTestId('order-actions')).toHaveCount(0);
      await expect(reviewer.getByTestId('timeline').locator('li[data-state="rejected"]')).toContainText(reason);

      await page.goto(`/compras/ordenes/${order.id}`);
      await expect(page.getByTestId('rejection')).toContainText(reason);
      await expect(page.getByTestId('order-actions')).toHaveCount(0);
    } finally {
      await finish(team, id);
    }
  });
});

test.describe('UC-PUR-009 Cancel a purchase order', () => {
  test('TC-PUR-009-01 cancel a draft on screen', async ({ page, browser }) => {
    const team = await people(page, browser);
    let id: string | null = null;
    const reason = 'El proveedor no puede entregar antes de la fecha requerida.';
    try {
      const order = await createOrder(page, 1);
      id = order.id;
      await page.goto(`/compras/ordenes/${order.id}`);
      await page.getByTestId('cancel').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByRole('button', { name: 'Conservar orden' })).toBeVisible();
      await confirmDialog(page, 'Cancelar orden', reason);
      await expect(page.getByText('Se canceló la orden.')).toBeVisible();
      await expect(status(page)).toHaveText('Cancelada');
      await expect(page.getByTestId('cancellation')).toContainText(reason);
      await expect(page.getByRole('heading', { name: order.number, level: 1 })).toBeVisible();
      await expect(page.getByTestId('order-actions')).toHaveCount(0);
    } finally {
      await finish(team, id);
    }
  });
});

test.describe('V270 T-BUD B3 The order names its business line and the account of its lines', () => {
  test('TC-PUR-003-15 the business line and a Gasto line account are saved and shown on the order', async ({ page, browser }) => {
    // The administrator sees the dimensions (`dimension.read`), which the purchasing assistant does not; both may create orders.
    await signIn(page, USERS.admin);
    const team: Partial<People> = { purchasing: page };
    let id: string | null = null;
    try {
      await page.goto('/compras/ordenes/nueva');
      await pick(page, page, 'Proveedor', SUPPLIER);
      await pick(page, page, 'Sucursal', BRANCH);
      await pick(page, page, 'Línea de negocio', 'Transporte');
      const line = page.locator('tr[data-line="1"]');
      await line.getByTestId('line-kind').locator('mat-form-field').click();
      await page.getByRole('option', { name: 'Gasto o servicio', exact: true }).click();
      await line.getByTestId('line-description').getByRole('textbox').fill('Papelería de la línea e2e');
      await line.getByTestId('line-quantity').getByRole('textbox').fill('1');
      await line.getByTestId('line-price').getByRole('textbox').fill('112');
      await line.getByTestId('line-price').getByRole('textbox').blur();

      // BR-PUR-026: a Gasto line cannot be saved without its account (the field asks for it).
      await page.getByTestId('save-draft').click();
      await expect(page).toHaveURL(/\/compras\/ordenes\/nueva$/);
      await pick(page, line, 'Cuenta', '612010109');
      await page.getByTestId('save-draft').click();
      await expect(page.getByText(/Se guardó el borrador OC-\d{4}-\d{6}\./)).toBeVisible();
      id = page.url().split('/').pop()!;

      // The order page names the business line and, under the line, the cell it will count against (BR-PUR-027).
      await expect(page.getByTestId('order-data')).toContainText('Transporte');
      const cell = page.getByTestId('order-lines').locator('tr[data-line="1"]').getByTestId('line-cell');
      await expect(cell).toContainText('612010109');
      await expect(cell).toContainText('· 01');
    } finally {
      await finish({ ...team, admin: page }, id);
    }
  });
});

test.describe('V270 T-BUD B3 The budget hint on an order line', () => {
  // Several people sign in and the cell is read through the API besides the screen: more than the default 30 s.
  test.setTimeout(90_000);
  test.beforeAll(async ({ browser }) => {
    await setBudgetable(browser, true);
    await ensureHintCell(browser, CURRENT_YEAR);
  });
  test.afterAll(async ({ browser }) => {
    await setBudgetable(browser, false);
  });

  test('TC-REP-040-07 a Gasto line that overdraws its cell shows the available budget and a warning, and saves all the same', async ({
    page,
    browser
  }) => {
    const team = await people(page, browser);
    let id: string | null = null;
    try {
      // The line is sized from what the cell has left now: other specs post on the same account, so no absolute figure is assumed.
      const now = await availabilityOf(page, CURRENT_YEAR, Number(today().slice(5, 7)));
      expect(now.accountBudgeted).toBe(true);
      await page.goto('/compras/ordenes/nueva');
      await pick(page, page, 'Proveedor', SUPPLIER);
      await pick(page, page, 'Sucursal', BRANCH);
      const line = page.locator('tr[data-line="1"]');
      await line.getByTestId('line-kind').locator('mat-form-field').click();
      await page.getByRole('option', { name: 'Gasto o servicio', exact: true }).click();
      await line.getByTestId('line-description').getByRole('textbox').fill('Gasto que sobregira e2e');
      await pick(page, line, 'Cuenta', '612010109');
      await line.getByTestId('line-quantity').getByRole('textbox').fill('1');
      await line
        .getByTestId('line-price')
        .getByRole('textbox')
        .fill(String(overdrawingPrice(now.available)));
      await line.getByTestId('line-price').getByRole('textbox').blur();

      const hint = line.getByTestId('budget-hint');
      await expect(hint).toBeVisible();
      await expect(hint.getByTestId('budget-available')).toBeVisible();
      await expect(hint).toHaveAttribute('data-warning', 'OVERDRAWN');
      await expect(hint.getByTestId('budget-warning')).toContainText('Superaría el disponible del presupuesto');

      // BR-REP-034: nothing is refused. The draft saves, and nothing of the warning is stored.
      await page.getByTestId('save-draft').click();
      await expect(page.getByText(/Se guardó el borrador OC-\d{4}-\d{6}\./)).toBeVisible();
      id = page.url().split('/').pop()!;
      expect(JSON.stringify(await orderOf(page, id))).not.toMatch(/OVERDRAWN|warning/);
    } finally {
      await finish(team, id);
    }
  });
});
