import { expect, test } from '@playwright/test';
import {
  adjustmentById,
  decideAdjustment,
  productByCode,
  rejectAdjustmentIfPending,
  requestAdjustment,
  stockByBranch
} from './support/inventory';
import { headers } from './support/api';
import { watchApi } from './support/lookups';
import { openMenuEntry } from './support/menu';
import { pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Every adjustment a spec makes is in the second demo company, of E2E-001 at 0101 (500 units seeded), requested by the purchasing
// assistant (COMPRAS_AUX: `stock_adjustment.create`, no `.approve`) and decided by the logistics manager (LOG_GER). Adjustments are
// never deleted nor voided (BR-INV-030): a spec leaves its pending ones rejected, and an applied exit is put back by an entry of the
// same quantity at the value the exit left at (a count's surplus, requested by the assistant and approved by the manager).

const units = (thousandths: number): string => (thousandths / 1000).toLocaleString('es-GT');
/** Integer cents as `formatMoney` writes them (`1,234.56`). */
const money = (cents: number): string => `${Math.floor(cents / 100).toLocaleString('en-US')}.${String(cents % 100).padStart(2, '0')}`;

test.describe('UC-INV-030..031 Stock adjustments', () => {
  test('TC-INV-030-01 list on screen', async ({ page, browser }) => {
    const assistant = await personPage(browser, USERS.purchasing2);
    await signIn(page, USERS.logistics2);
    const adjustment = await requestAdjustment(assistant, '0101', 'PRODUCTO_DANADO', 'E2E-001', 1);
    try {
      await openMenuEntry(page, 'stock-adjustments');
      await expect(page.getByRole('heading', { name: 'Ajustes de inventario', level: 1 })).toBeVisible();
      // "Autorizaciones" filters the pending ones (the control centre's `?estado=PENDIENTE`).
      // The tiles say what they count (INVENTORY-05): the approver's third tile reads "Por aprobar".
      await expect(page.locator('[data-tile="autorizaciones"]')).toContainText('Por aprobar');
      await page.locator('[data-tile="autorizaciones"]').getByRole('button').click();
      await expect(page).toHaveURL(/estado=PENDIENTE/);
      const row = page.locator(`tr[data-number="${adjustment.number}"]`);
      await expect(row.getByTestId('adjustment-status')).toHaveText('Pendiente');
      await expect(row.getByTestId('adjustment-reason')).toContainText('Producto dañado');
      await expect(row.getByTestId('requested-by')).toHaveText('Compras Otra');
      // The manager did not request it: both actions, enabled.
      await expect(row.getByTestId('approve').getByRole('button')).toBeEnabled();
      await expect(row.getByTestId('reject').getByRole('button')).toBeEnabled();

      // The assistant holds no stock_adjustment.approve: neither action, and "Nuevo ajuste".
      await assistant.goto('/inventario/ajustes?estado=PENDIENTE');
      const own = assistant.locator(`tr[data-number="${adjustment.number}"]`);
      await expect(own.getByTestId('adjustment-status')).toHaveText('Pendiente');
      await expect(own.getByTestId('approve')).toHaveCount(0);
      await expect(own.getByTestId('reject')).toHaveCount(0);
      await expect(assistant.getByTestId('new-adjustment')).toBeVisible();
    } finally {
      await rejectAdjustmentIfPending(page, adjustment.id);
      await assistant.context().close();
    }
  });

  test('TC-INV-031-01 the page on screen', async ({ page, browser }) => {
    const assistant = await personPage(browser, USERS.purchasing2);
    await signIn(page, USERS.logistics2);
    const adjustment = await requestAdjustment(assistant, '0101', 'PRODUCTO_VENCIDO', 'E2E-001', 2);
    try {
      // The manager reads costs: the branch's stock and average now, from the product (UC-INV-002).
      const product = await productByCode(page, 'E2E-001');
      const row = (product as unknown as { stock: { branch: { code: string }; quantity: number; averageCost: number }[] }).stock.find(
        (item) => item.branch.code === '0101'
      )!;
      await page.goto('/inventario/ajustes?estado=PENDIENTE');
      await page.locator(`tr[data-number="${adjustment.number}"]`).getByRole('link', { name: adjustment.number }).click();
      await expect(page.getByRole('heading', { name: `Ajuste ${adjustment.number}`, level: 1 })).toBeVisible();
      await expect(page.getByTestId('adjustment-status')).toHaveText('Pendiente');

      const line = page.getByTestId('adjustment-line').filter({ hasText: 'E2E-001' });
      await expect(line).toContainText('Salida');
      await expect(line.getByTestId('line-available')).toContainText(units(row.quantity));
      await expect(line.getByTestId('line-average')).toHaveText(money(row.averageCost));
      // The exit's estimated value: 2 units at the average (UC-INV-031).
      await expect(line.getByTestId('line-estimated')).toHaveText(money(row.averageCost * 2));

      // The round: the submission done by the assistant, the approval waiting.
      const timeline = page.getByTestId('timeline');
      await expect(timeline.locator('[data-step="1"]')).toHaveAttribute('data-state', 'done');
      await expect(timeline.locator('[data-step="1"]')).toContainText('Compras Otra');
      await expect(timeline.locator('[data-step="2"]')).toHaveAttribute('data-state', 'current');

      await expect(page.getByTestId('approve').getByRole('button')).toBeEnabled();
      await expect(page.getByTestId('reject').getByRole('button')).toBeEnabled();
    } finally {
      await rejectAdjustmentIfPending(page, adjustment.id);
      await assistant.context().close();
    }
  });
});

test.describe('UC-INV-032..034 Request, approve and reject stock adjustments', () => {
  test('TC-INV-032-01 request on screen', async ({ page, browser }) => {
    const manager = await personPage(browser, USERS.logistics2);
    let id: string | null = null;
    try {
      await signIn(page, USERS.purchasing2);
      const before = (await stockByBranch(page, 'E2E-001'))['0101'] ?? 0;
      await page.goto('/inventario/ajustes');
      await page.getByTestId('new-adjustment').click();
      await expect(page.getByRole('heading', { name: 'Nuevo ajuste', level: 1 })).toBeVisible();

      await page.getByRole('combobox', { name: 'Sucursal' }).fill('0101');
      await page.getByRole('option').filter({ hasText: '0101' }).click();
      await page.getByTestId('adjustment-reason').locator('mat-form-field').click();
      await page.getByRole('option', { name: 'Producto dañado', exact: true }).click();
      await expect(page.getByRole('listbox')).toHaveCount(0);

      const line = page.getByTestId('adjustment-form-line').first();
      await line.getByRole('combobox', { name: 'Producto' }).fill('E2E-001');
      await page.getByRole('option').filter({ hasText: 'E2E-001' }).click();
      await line.getByLabel('Cantidad').fill('1');
      // The form shows the exit's stock at the branch, and no value field on an exit (it leaves at the average).
      await expect(line.getByTestId('line-available')).toHaveText(`${units(before)} unidad`);
      await expect(line.getByTestId('line-value')).toHaveCount(0);
      await expect(line.getByTestId('line-at-average')).toBeVisible();

      // The number comes from the API's answer, so `finally` can close the request whatever the screen shows.
      const created = page.waitForResponse(
        (response) => response.url().endsWith('/api/v1/stock-adjustments') && response.request().method() === 'POST'
      );
      await page.getByTestId('adjustment-submit').click();
      const answer = await created;
      expect(answer.status()).toBe(201);
      const saved = (await answer.json()) as { id: string; number: string };
      id = saved.id;

      await expect(page.getByText(`Se solicitó el ajuste ${saved.number}.`)).toBeVisible();
      await expect(page.getByRole('heading', { name: `Ajuste ${saved.number}`, level: 1 })).toBeVisible();
      await expect(page.getByTestId('adjustment-status')).toHaveText('Pendiente');
      // The assistant cannot decide it: no action on its own page.
      await expect(page.getByTestId('approve')).toHaveCount(0);
    } finally {
      if (id) await rejectAdjustmentIfPending(manager, id);
      await manager.context().close();
    }
  });

  test('TC-INV-032-09 the cashier requests "Consumo interno" with the lookups only', async ({ page, browser }) => {
    // The first company's cashier (CAJERO: `stock_adjustment.create`, the lookup codes, no `account.read` nor `dimension.read`) asks for
    // one unit of AB-004 (80 at 0101; no spec of another area moves it), which the administrator makes available for consumption for
    // this run; the logistics manager closes the request.
    const admin = await personPage(browser, USERS.admin);
    const manager = await personPage(browser, USERS.logistics);
    const product = await productByCode(admin, 'AB-004');
    const setConsumable = async (consumable: boolean): Promise<void> => {
      const current = (await (await admin.request.get(`/api/v1/products/${product.id}`)).json()) as {
        version: number;
        consumable: boolean;
      };
      if (current.consumable === consumable) return;
      const answer = await admin.request.patch(`/api/v1/products/${product.id}`, {
        data: { consumable },
        headers: await headers(admin, { 'If-Match': `"${current.version}"` })
      });
      if (!answer.ok()) throw new Error(`setting consumable answered ${answer.status()}: ${await answer.text()}`);
    };
    let id: string | null = null;
    await setConsumable(true);
    try {
      await signIn(page, USERS.cashier);
      const api = watchApi(page);
      await page.goto('/inventario/ajustes');
      await page.getByTestId('new-adjustment').click();
      await expect(page.getByRole('heading', { name: 'Nuevo ajuste', level: 1 })).toBeVisible();

      await page.getByRole('combobox', { name: 'Sucursal' }).fill('0101');
      await page.getByRole('option').filter({ hasText: '0101' }).click();
      await page.getByTestId('adjustment-reason').locator('mat-form-field').click();
      await page.getByRole('option', { name: 'Consumo interno', exact: true }).click();

      // The account picker lists what `purpose=CONSUMPTION` answers: expense accounts no system role names.
      const offered = (await (await page.request.get('/api/v1/account-lookup?purpose=CONSUMPTION&size=200')).json()) as {
        items: { code: string; family: string; systemRoles: string[] }[];
      };
      expect(offered.items.length).toBeGreaterThan(0);
      expect(offered.items.every((account) => account.family === 'EXPENSE' && account.systemRoles.length === 0)).toBe(true);
      const account = page.getByTestId('adjustment-consumption-account');
      await account.getByRole('combobox').click();
      // The combobox shows at most 50 options at a time (`MAX_SHOWN`): the rest is reached by typing.
      await expect(page.getByRole('option')).toHaveCount(Math.min(offered.items.length, 50));
      await page.keyboard.press('Escape');
      await pick(page, account, 'Cuenta de consumo', 'Papeleria y utiles');
      await pick(page, page.getByTestId('adjustment-cost-center'), 'Centro de costo', 'Administración');

      const line = page.getByTestId('adjustment-form-line').first();
      await line.getByRole('combobox', { name: 'Producto' }).fill('AB-004');
      await page.getByRole('option').filter({ hasText: 'AB-004' }).click();
      await line.getByLabel('Cantidad').fill('1');

      const created = page.waitForResponse(
        (response) => response.url().endsWith('/api/v1/stock-adjustments') && response.request().method() === 'POST'
      );
      await page.getByTestId('adjustment-submit').click();
      const answer = await created;
      expect(answer.status()).toBe(201);
      const saved = (await answer.json()) as { id: string; number: string };
      id = saved.id;

      await expect(page.getByText(`Se solicitó el ajuste ${saved.number}.`)).toBeVisible();
      await expect(page.getByTestId('adjustment-status')).toHaveText('Pendiente');
      expect(api.requests.some((request) => request.startsWith('GET /api/v1/account-lookup'))).toBe(true);
      expect(api.requests.some((request) => request.startsWith('GET /api/v1/dimension-lookup/cost-centers'))).toBe(true);
      expect(api.screenReads()).toEqual([]);
      expect(api.forbidden).toEqual([]);
    } finally {
      if (id) await rejectAdjustmentIfPending(manager, id);
      await setConsumable(false);
      await admin.context().close();
      await manager.context().close();
    }
  });

  test('TC-INV-033-01 approve on screen', async ({ page, browser }) => {
    const assistant = await personPage(browser, USERS.purchasing2);
    const before = await stockByBranch(assistant, 'E2E-001');
    await signIn(page, USERS.logistics2);
    // Requested once the manager is signed in, so `finally` always has someone to close it with.
    const adjustment = await requestAdjustment(assistant, '0101', 'PRODUCTO_DANADO', 'E2E-001', 2);
    try {
      await page.goto(`/inventario/ajustes/${adjustment.id}`);
      await page.getByTestId('approve').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog).toContainText(`Aprobar el ajuste ${adjustment.number}`);
      await expect(dialog.getByTestId('approve-line')).toContainText('E2E-001');
      await dialog.getByTestId('approve-confirm').click();
      // LOG_GER holds no journal.read, so the API names no entry for it (UC-INV-030): the notice without the entry's number.
      await expect(page.getByText('Se aprobó el ajuste.')).toBeVisible();
      await expect(page.getByTestId('adjustment-status')).toHaveText('Aplicado');
      await expect(page.getByTestId('timeline').locator('[data-step="2"]')).toContainText('Logística Otra');
      await expect(page.getByTestId('entry-hidden')).toBeVisible();

      // The entry posted: its number for who reads the journal (the company's administrator), shown with the notice to them.
      const admin = await personPage(browser, USERS.admin2);
      try {
        const applied = await adjustmentById(admin, adjustment.id);
        expect(applied.entry?.number).toMatch(/^AJ-\d{4}-\d{6}$/);
        await admin.goto(`/inventario/ajustes/${adjustment.id}`);
        await expect(admin.getByTestId('entry-link')).toHaveText(applied.entry!.number);
      } finally {
        await admin.context().close();
      }

      // On "Existencias" the branch fell by 2.
      await openMenuEntry(page, 'stock');
      const product = page.getByTestId('stock').locator('tr[data-code="E2E-001"]');
      await expect(product.locator('td[data-branch="0101"]')).toContainText(units((before['0101'] ?? 0) - 2000));
    } finally {
      // The stock goes back: an entry of the same quantity at the value the exit left at, or the request closed if never approved.
      const now = await adjustmentById(page, adjustment.id);
      if (now.status === 'APLICADO') {
        const back = await requestAdjustment(assistant, '0101', 'SOBRANTE_CONTEO', 'E2E-001', 2, { countReference: 'e2e: restore' });
        await decideAdjustment(page, back.id, 'approve', { lines: [{ lineNo: 1, value: now.valueOut }] });
      } else {
        await rejectAdjustmentIfPending(page, adjustment.id);
      }
      expect(await stockByBranch(page, 'E2E-001')).toEqual(before);
      await assistant.context().close();
    }
  });

  test('TC-INV-034-01 reject on screen', async ({ page, browser }) => {
    const assistant = await personPage(browser, USERS.purchasing2);
    const before = await stockByBranch(assistant, 'E2E-001');
    await signIn(page, USERS.logistics2);
    const adjustment = await requestAdjustment(assistant, '0101', 'FALTANTE_CONTEO', 'E2E-001', 1, { countReference: 'CONTEO-E2E' });
    try {
      await page.goto('/inventario/ajustes?estado=PENDIENTE');
      const row = page.locator(`tr[data-number="${adjustment.number}"]`);
      await row.getByTestId('reject').click();
      const dialog = page.locator('mat-dialog-container');
      await dialog.getByLabel('Motivo del rechazo').fill('El conteo se repetirá el lunes.');
      await dialog.getByRole('button', { name: 'Rechazar' }).click();
      await expect(page.getByText('Se rechazó el ajuste.')).toBeVisible();

      await page.goto(`/inventario/ajustes?q=${adjustment.number}`);
      const closed = page.locator(`tr[data-number="${adjustment.number}"]`);
      await expect(closed.getByTestId('adjustment-status')).toHaveText('Rechazado');
      await expect(closed.getByTestId('rejection-reason')).toHaveText('El conteo se repetirá el lunes.');
      await expect(closed.getByTestId('approve')).toHaveCount(0);
      await expect(closed.getByTestId('reject')).toHaveCount(0);
      // Nothing moved.
      expect(await stockByBranch(page, 'E2E-001')).toEqual(before);
    } finally {
      await rejectAdjustmentIfPending(page, adjustment.id);
      await assistant.context().close();
    }
  });
});
