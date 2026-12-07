import { expect, test } from '@playwright/test';
import { choose, decide, rejectIfPending, requestTransfer, stockByBranch, transferByNumber } from './support/inventory';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

// The first company's one pending transfer (db/seeds/090_demo_inventory.sql, requested by compras@) is only read: no spec confirms
// a dialog there. Every transfer a spec makes is in the second company, of E2E-001, and is left closed: a rejected request moves
// nothing, and an authorised one is moved back by a reverse transfer (requested by the assistant, authorised by the manager),
// since transfers are never deleted.

test.describe('UC-INV-008 Transfers', () => {
  test('TC-INV-008-01 list on screen', async ({ page, browser }) => {
    await signIn(page, USERS.logistics);
    await openMenuEntry(page, 'transfers');
    await expect(page.getByRole('heading', { name: 'Traslados entre sucursales', level: 1 })).toBeVisible();
    const seeded = page.getByTestId('transfers').locator('tr[data-status="PENDIENTE"]').filter({ hasText: 'AB-001' }).first();
    await expect(seeded.getByTestId('transfer-status')).toHaveText('Pendiente');
    await expect(seeded).toContainText('Compras Demo');
    // The route: the codes (a screen reader hears "hacia" between them) and the names.
    await expect(seeded).toContainText(/0101 → .*0201/);
    await expect(seeded).toContainText('ASTRA Zona 12 → Escuintla');
    // The logistics manager did not request it: both actions, enabled.
    await expect(seeded.getByTestId('approve').getByRole('button')).toBeEnabled();
    await expect(seeded.getByTestId('reject').getByRole('button')).toBeEnabled();
    const number = await seeded.getAttribute('data-number');

    // The purchasing assistant holds no stock_transfer.approve: neither action.
    const assistant = await personPage(browser, USERS.purchasing);
    await assistant.goto('/inventario/traslados');
    const row = assistant.locator(`tr[data-number="${number}"]`);
    await expect(row.getByTestId('transfer-status')).toHaveText('Pendiente');
    await expect(row.getByTestId('approve')).toHaveCount(0);
    await expect(row.getByTestId('reject')).toHaveCount(0);
    await expect(assistant.getByTestId('new-transfer')).toBeVisible();
  });
});

test.describe('UC-INV-009..011 Request, authorise and reject transfers', () => {
  test('TC-INV-009-01 request on screen', async ({ page, browser }) => {
    const manager = await personPage(browser, USERS.logistics2);
    let number: string | null = null;
    try {
      await signIn(page, USERS.purchasing2);
      await page.goto('/inventario/traslados');
      await page.getByTestId('new-transfer').click();
      const dialog = page.locator('mat-dialog-container');
      await choose(page, dialog.getByTestId('origin'), '0101 ASTRA Zona 12');
      await choose(page, dialog.getByTestId('destination'), '0201 Escuintla');
      await dialog.getByRole('combobox', { name: 'Producto' }).fill('E2E-001');
      await page.getByRole('option').filter({ hasText: 'E2E-001' }).click();
      // The origin's stock of the product, formatted (UC-INV-009 step 1).
      const before = (await stockByBranch(page, 'E2E-001'))['0101'] ?? 0;
      await expect(dialog.getByTestId('available')).toContainText(
        `Existencia en 0101 ASTRA Zona 12: ${(before / 1000).toLocaleString('es-GT')}`
      );
      // Above the origin's stock: refused next to the field, as the API would (BR-INV-002).
      await dialog.getByLabel('Cantidad').fill(String(before / 1000 + 1));
      await dialog.getByLabel('Cantidad').blur();
      await expect(dialog).toContainText('Supera la existencia disponible en el origen');
      await dialog.getByLabel('Cantidad').fill('5');
      // The number comes from the API's answer, so `finally` can close the request whatever the screen shows.
      const created = page.waitForResponse(
        (response) => response.url().endsWith('/api/v1/stock-transfers') && response.request().method() === 'POST'
      );
      await dialog.getByTestId('request-transfer').click();
      const answer = await created;
      if (answer.status() === 201) number = ((await answer.json()) as { number: string }).number;
      expect(answer.status()).toBe(201);

      await expect(page.getByText(`Se solicitó el traslado ${number}.`)).toBeVisible();
      const row = page.locator(`tr[data-number="${number}"]`);
      await expect(row.getByTestId('transfer-status')).toHaveText('Pendiente');
      await expect(row).toContainText('Compras Otra');
    } finally {
      if (number) await rejectIfPending(manager, number);
    }
  });

  test('TC-INV-010-01 authorise on screen', async ({ page, browser }) => {
    const assistant = await personPage(browser, USERS.purchasing2);
    const before = await stockByBranch(assistant, 'E2E-001');
    await signIn(page, USERS.logistics2);
    // Requested once the manager is signed in, so `finally` always has someone to close it with.
    const transfer = await requestTransfer(assistant, 'E2E-001', '0101', '0201', 3);
    try {
      await openMenuEntry(page, 'transfers');
      const row = page.locator(`tr[data-number="${transfer.number}"]`);
      await row.getByTestId('approve').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog).toContainText('Se moverá E2E-001 Café molido 400 g, cantidad 3 (unidad)');
      await dialog.getByRole('button', { name: 'Autorizar' }).click();
      await expect(page.getByText(`Se autorizó el traslado ${transfer.number}.`)).toBeVisible();
      await expect(row.getByTestId('transfer-status')).toHaveText('Completado');
      await expect(row.getByTestId('decided')).toContainText('Logística Otra');

      // On "Existencias" the origin fell and the destination rose by 3.
      await openMenuEntry(page, 'stock');
      const product = page.getByTestId('stock').locator('tr[data-code="E2E-001"]');
      const units = (thousandths: number): string => (thousandths / 1000).toLocaleString('es-GT');
      await expect(product.locator('td[data-branch="0101"]')).toContainText(units((before['0101'] ?? 0) - 3000));
      await expect(product.locator('td[data-branch="0201"]')).toContainText(units((before['0201'] ?? 0) + 3000));
    } finally {
      // The stock goes back: the reverse transfer, or the request closed if it was never authorised.
      const now = await transferByNumber(page, transfer.number);
      if (now.status === 'COMPLETADO') {
        const back = await requestTransfer(assistant, 'E2E-001', '0201', '0101', 3);
        await decide(page, back.number, 'approve');
      } else {
        await rejectIfPending(page, transfer.number);
      }
      expect(await stockByBranch(page, 'E2E-001')).toEqual(before);
    }
  });

  test('TC-INV-011-01 reject on screen', async ({ page, browser }) => {
    await signIn(page, USERS.logistics2);
    const transfer = await requestTransfer(await personPage(browser, USERS.purchasing2), 'E2E-001', '0101', '0201', 2);
    try {
      await page.goto('/inventario/traslados?estado=PENDIENTE');
      const row = page.locator(`tr[data-number="${transfer.number}"]`);
      await row.getByTestId('reject').click();
      const dialog = page.locator('mat-dialog-container');
      await dialog.getByLabel('Motivo del rechazo').fill('Escuintla ya recibió café esta semana.');
      await dialog.getByRole('button', { name: 'Rechazar' }).click();
      await expect(page.getByText(`Se rechazó el traslado ${transfer.number}.`)).toBeVisible();

      await page.goto(`/inventario/traslados?q=${transfer.number}`);
      const closed = page.locator(`tr[data-number="${transfer.number}"]`);
      await expect(closed.getByTestId('transfer-status')).toHaveText('Rechazado');
      await expect(closed.getByTestId('rejection-reason')).toHaveText('Escuintla ya recibió café esta semana.');
      await expect(closed.getByTestId('approve')).toHaveCount(0);
      await expect(closed.getByTestId('reject')).toHaveCount(0);
    } finally {
      await rejectIfPending(page, transfer.number);
    }
  });
});
