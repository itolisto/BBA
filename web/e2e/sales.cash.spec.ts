import { type Page, expect, test } from '@playwright/test';
import {
  closeBalanced,
  DEPOSIT_BANK,
  closeCounted,
  closeOpenSessions,
  correctDeposit,
  counterSale,
  deposit,
  freshSlip,
  openSession,
  reviewClose,
  SEEDED_LIMIT,
  sessionOf,
  setDifferenceLimit,
  voidCorrections
} from './support/cash';
import { setCostCenterSettings, watchApi } from './support/lookups';
import { confirmDialog, pick } from './support/purchase-orders';
import { importLines, lineReference, resetStatements } from './support/reconciliation';
import { type SaleJson, dimensionId, money, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

/**
 * The cash session screens (UC-POS-001, -002, -004, -005, -006) as the seeded cashier of the first demo company (`cajero@`), who no
 * helper of another spec opens a session for. Each test starts and ends by closing whatever session the cashier left open, balanced;
 * the sales it issues are voided afterwards by the finance manager, after the close, so the frozen figures stay as the test left them
 * (BR-POS-005). A session, a deposit and an entry are never deleted: they stay closed or voided.
 */

const figure = (page: Page, id: string) => page.getByTestId(id).locator('.figure');

test.describe('UC-POS-001 List cash sessions', () => {
  test('TC-POS-001-01 list on screen', async ({ page, browser }) => {
    const cashier = await personPage(browser, USERS.cashier);
    await closeOpenSessions(cashier);
    // A session the spec opens with a float of Q150.00 and closes at once, balanced, as the cashier.
    const session = await openSession(cashier, 15_000);
    await closeBalanced(cashier, session.id);

    await signIn(page, USERS.treasury);
    await openMenuEntry(page, 'cash-sessions');
    await expect(page.getByRole('heading', { name: 'Sesiones de caja', level: 1 })).toBeVisible();
    await expect(page.getByTestId('open-session')).toBeVisible();
    const row = page.getByTestId('cash-sessions').locator(`tr[data-number="${session.number}"]`);
    await expect(row).toHaveCount(1);
    await expect(row.getByTestId('session-branch')).toContainText('0101');
    await expect(row.getByTestId('session-cashier')).toHaveText('Cajera Demo');
    await expect(row.getByTestId('session-status')).toHaveText('Cerrada');
    await expect(row.getByTestId('session-float')).toHaveText(money(15_000));
    await expect(row.getByTestId('session-expected')).toHaveText(money(15_000));
    await expect(row.getByTestId('session-counted')).toHaveText(money(15_000));
    await expect(row.getByTestId('session-difference')).toHaveText('Cuadra');

    // A row opens the session's page.
    await row.getByTestId('session-link').click();
    await expect(page.getByRole('heading', { name: session.number, level: 1 })).toBeVisible();
    await expect(page.getByTestId('session-status')).toHaveText('Cerrada');

    // The auditor reads the list too, without "Abrir caja" (no cash.operate).
    const auditor = await personPage(browser, USERS.auditor);
    await auditor.goto('/ventas/caja/sesiones');
    await expect(auditor.getByTestId('cash-sessions').locator(`tr[data-number="${session.number}"]`)).toHaveCount(1);
    await expect(auditor.getByTestId('open-session')).toHaveCount(0);
  });
});

test.describe('UC-POS-002 See a cash session', () => {
  test('TC-POS-002-01 session page on screen', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const sales: SaleJson[] = [];
    await closeOpenSessions(page);
    try {
      // Float Q100.00; a cash sale of Q10.00 with Q20.00 received and a card sale of Q5.00; a deposit of Q5.00 (only the sales'
      // cash is deposited, never the float: BR-POS-002, the 7d fix round).
      const session = await openSession(page, 10_000);
      sales.push(await counterSale(page, 2, 'CASH', 2_000), await counterSale(page, 1, 'CARD'));
      const deposited = await deposit(page, session.id, 500);
      const entry = deposited.cashDeposits![0].entry.number;

      // The cashier opens it from the counter's header.
      await page.goto('/ventas/punto-de-venta');
      await page.getByTestId('counter-session-link').click();
      await expect(page.getByRole('heading', { name: session.number, level: 1 })).toBeVisible();
      await expect(figure(page, 'figure-float')).toHaveText(`Q ${money(10_000)}`);
      await expect(figure(page, 'figure-cash-sales')).toHaveText(`Q ${money(sales[0].total)}`);
      await expect(figure(page, 'figure-deposits')).toHaveText(`Q ${money(500)}`);
      await expect(figure(page, 'figure-expected')).toHaveText(`Q ${money(10_000 + sales[0].total - 500)}`);
      await expect(figure(page, 'figure-card-sales')).toHaveText(`Q ${money(sales[1].total)}`);
      await expect(page.getByTestId('figure-card-sales')).toContainText('No forman parte del efectivo');
      const table = page.getByTestId('session-sales');
      await expect(table.locator(`tr[data-number="${sales[0].number}"]`).getByTestId('sale-form')).toHaveText('Efectivo');
      await expect(table.locator(`tr[data-number="${sales[1].number}"]`).getByTestId('sale-form')).toHaveText('Tarjeta');
      await expect(page.getByTestId('session-deposits')).toContainText(entry);
      await expect(page.getByTestId('record-deposit')).toBeVisible();
      await expect(page.getByTestId('close-session')).toBeVisible();

      // The treasurer reads every session, without the cashier's actions.
      const treasury = await personPage(browser, USERS.treasury);
      await treasury.goto(`/ventas/caja/${session.id}`);
      await expect(treasury.getByRole('heading', { name: session.number, level: 1 })).toBeVisible();
      await expect(figure(treasury, 'figure-expected')).toHaveText(`Q ${money(10_000 + sales[0].total - 500)}`);
      await expect(treasury.getByTestId('record-deposit')).toHaveCount(0);
      await expect(treasury.getByTestId('close-session')).toHaveCount(0);
    } finally {
      await closeOpenSessions(page);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});

test.describe('UC-POS-004 Deposit cash to a bank account', () => {
  test('TC-POS-004-01 deposit on screen', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const sales: SaleJson[] = [];
    await closeOpenSessions(page);
    try {
      const session = await openSession(page);
      sales.push(await counterSale(page, 4));
      const expected = sales[0].total;
      const slip = freshSlip();

      await openMenuEntry(page, 'cash-desk');
      await expect(page.getByRole('heading', { name: 'Caja', level: 1 })).toBeVisible();
      await expect(page.getByTestId('session-number')).toHaveText(session.number);
      await expect(figure(page, 'figure-expected')).toHaveText(`Q ${money(expected)}`);
      await page.getByTestId('record-deposit').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('deposit-expected')).toHaveText(`Q ${money(expected)}`);
      await dialog.getByRole('combobox', { name: 'Cuenta bancaria' }).click();
      await page.getByRole('option', { name: new RegExp(DEPOSIT_BANK) }).click();
      await dialog.getByTestId('deposit-amount').locator('input').fill('5.00');
      await dialog.getByTestId('deposit-slip').getByRole('textbox').fill(slip);
      await dialog.getByTestId('confirm-deposit').getByRole('button').click();

      await expect(
        page.getByText(/Depósito de Q 5\.00 registrado con la partida IN-\d{4}-\d{6}, pendiente de conciliación bancaria\./)
      ).toBeVisible();
      await expect(dialog).toHaveCount(0);
      const row = page.getByTestId('session-deposits').locator(`tr[data-slip="${slip}"]`);
      // Since slice 14e a deposit waits in transit until treasury confirms it (UC-POS-021).
      await expect(row.getByTestId('deposit-status')).toHaveText('En tránsito');
      await expect(row.getByTestId('deposit-amount')).toHaveText(money(500));
      await expect(figure(page, 'figure-deposits')).toHaveText(`Q ${money(500)}`);
      await expect(figure(page, 'figure-expected')).toHaveText(`Q ${money(expected - 500)}`);
    } finally {
      // The close counts the rest (balanced).
      await closeOpenSessions(page);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });

  test('TC-POS-004-14 a deposit from a closed session on screen', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const sales: SaleJson[] = [];
    await closeOpenSessions(page);
    try {
      const session = await openSession(page);
      sales.push(await counterSale(page, 2));
      const total = sales[0].total;
      await closeBalanced(page, session.id);
      const slip = freshSlip();

      await page.goto(`/ventas/caja/${session.id}`);
      await expect(page.getByTestId('session-status')).toHaveText('Cerrada');
      // UC-POS-004 A3: the cash still in the safe, the count above the float, is deposited from the closed session.
      await expect(figure(page, 'figure-to-deposit')).toHaveText(`Q ${money(total)}`);
      await page.getByTestId('record-deposit').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('deposit-available')).toHaveText(`Q ${money(total)}`);
      await dialog.getByRole('combobox', { name: 'Cuenta bancaria' }).click();
      await page.getByRole('option', { name: new RegExp(DEPOSIT_BANK) }).click();
      await dialog
        .getByTestId('deposit-amount')
        .locator('input')
        .fill((total / 100).toFixed(2));
      await dialog.getByTestId('deposit-slip').getByRole('textbox').fill(slip);
      await dialog.getByTestId('confirm-deposit').getByRole('button').click();

      await expect(page.getByText(/registrado con la partida IN-\d{4}-\d{6}, pendiente de conciliación bancaria\./)).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(figure(page, 'figure-to-deposit')).toHaveText(`Q ${money(0)}`);
      await expect(page.getByTestId('record-deposit')).toHaveCount(0);
      const row = page.getByTestId('session-deposits').locator(`tr[data-slip="${slip}"]`);
      // Since slice 14e a deposit waits in transit until treasury confirms it (UC-POS-021).
      await expect(row.getByTestId('deposit-status')).toHaveText('En tránsito');
    } finally {
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});

test.describe('UC-POS-005 Close a cash session', () => {
  test('TC-POS-005-01 close with a shortage on screen', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    // CASH_DIFFERENCE names the provisional 613010108 in the seeds (the 7d fix round, a-32 pending). The seeds set the first
    // company's limit at Q0.00 (slice 15b, D6), so the spec raises it to Q100.00 for its run: Q1.00 is then within the limit and
    // posts at once; `finally` puts the seeded limit back.
    const sales: SaleJson[] = [];
    await closeOpenSessions(page);
    await setDifferenceLimit(admin, 10_000);
    try {
      const session = await openSession(page);
      sales.push(await counterSale(page, 2));
      const expected = sales[0].total;

      await page.goto('/ventas/caja');
      await page.getByTestId('close-session').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('close-expected')).toHaveText(`Q ${money(expected)}`);
      await dialog
        .getByTestId('close-count')
        .locator('input')
        .fill(money(expected - 100));
      // The difference shows as the cashier types, and asks for the notes.
      await expect(dialog.getByTestId('close-difference')).toContainText('Faltante de Q 1.00');
      await dialog.getByTestId('close-notes').getByRole('textbox').fill('Billete de Q1 faltante (e2e)');
      await dialog.getByTestId('confirm-close').getByRole('button').click();

      await expect(
        page.getByText(new RegExp(`Caja ${session.number} cerrada con un faltante de Q 1\\.00; se registró la partida EG-\\d{4}-\\d{6}\\.`))
      ).toBeVisible();
      await expect(page).toHaveURL(new RegExp(`/ventas/caja/${session.id}$`));
      await expect(page.getByTestId('session-status')).toHaveText('Cerrada');
      await expect(page.getByTestId('session-close').getByTestId('close-difference')).toHaveText('Faltante de Q 1.00');
      await expect(page.getByTestId('session-close').getByTestId('close-counted')).toHaveText(`Q ${money(expected - 100)}`);
      // No close on a closed session; its cash above the float is still deposited from it (UC-POS-004 A3).
      await expect(page.getByTestId('close-session')).toHaveCount(0);
      await expect(figure(page, 'figure-to-deposit')).toHaveText(`Q ${money(expected - 100)}`);
      await expect(page.getByTestId('record-deposit')).toHaveCount(1);
      const closed = await sessionOf(page, session.id);
      expect(closed.difference).toBe(-100);
      expect(closed.closeEntry?.number).toMatch(/^EG-\d{4}-\d{6}$/);
    } finally {
      await setDifferenceLimit(admin, SEEDED_LIMIT);
      await closeOpenSessions(page);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
  test('TC-POS-005-21 the cashier closes with a difference, the dimensions prefilled from the lookups', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    const sales: SaleJson[] = [];
    await closeOpenSessions(page);
    await setDifferenceLimit(admin, 10_000);
    // The shortage account (CASH_DIFFERENCE, 613010108) requires a cost centre and names "01 Administración"; the overage account
    // (CASH_OVERAGE, 421010105) names "03 Operaciones" (set so the lookup answers both roles with a default). Both are put back in `finally`.
    const restoreShortage = await setCostCenterSettings(admin, '613010108', 'EXPENSE', {
      require: true,
      costCenterId: await dimensionId(admin, 'cost-centers', '01')
    });
    const restoreOverage = await setCostCenterSettings(admin, '421010105', 'INCOME', {
      require: true,
      costCenterId: await dimensionId(admin, 'cost-centers', '03')
    });
    const api = watchApi(page);
    try {
      const session = await openSession(page);
      sales.push(await counterSale(page, 2));
      const expected = sales[0].total;

      await page.goto('/ventas/caja');
      await page.getByTestId('close-session').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('close-expected')).toHaveText(`Q ${money(expected)}`);
      const cost = dialog.getByTestId('close-cost-center');
      await dialog
        .getByTestId('close-count')
        .locator('input')
        .fill(money(expected - 500));
      await expect(dialog.getByTestId('close-difference')).toContainText('Faltante de Q 5.00');
      // The shortage account's default is proposed and the field is marked required, with no picker touched.
      await expect(cost.getByRole('combobox')).toHaveValue(/Administración/);
      await expect(cost).toContainText('Obligatorio: la cuenta de la diferencia lo exige');

      await dialog.getByTestId('close-notes').getByRole('textbox').fill('Billete de Q5 faltante (e2e, lookups)');
      await dialog.getByTestId('confirm-close').getByRole('button').click();

      await expect(
        page.getByText(new RegExp(`Caja ${session.number} cerrada con un faltante de Q 5\\.00; se registró la partida EG-\\d{4}-\\d{6}\\.`))
      ).toBeVisible();
      await expect(page.getByTestId('session-status')).toHaveText('Cerrada');
      expect((await sessionOf(page, session.id)).difference).toBe(-500);

      expect(api.requests.some((line) => line.startsWith('GET /api/v1/account-lookup'))).toBe(true);
      expect(api.requests.some((line) => line.startsWith('GET /api/v1/dimension-lookup/cost-centers'))).toBe(true);
      expect(api.screenReads()).toEqual([]);
      expect(api.forbidden).toEqual([]);
    } finally {
      await closeOpenSessions(page);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
      await restoreShortage();
      await restoreOverage();
      await setDifferenceLimit(admin, SEEDED_LIMIT);
    }
  });
  test('TC-POS-005-17 a close above the limit on screen', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const treasury = await personPage(browser, USERS.treasury);
    const sales: SaleJson[] = [];
    let sessionId: string | null = null;
    await closeOpenSessions(page);
    try {
      const session = await openSession(page);
      sessionId = session.id;
      sales.push(await counterSale(page, 40));
      const expected = sales[0].total;

      await page.goto('/ventas/caja');
      await page.getByTestId('close-session').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await dialog
        .getByTestId('close-count')
        .locator('input')
        .fill(money(expected - 15_000));
      // Q150.00 short is above the first company's seeded limit of Q0.00 (BR-POS-007, slice 15b D6): the dialog says the close
      // will wait for review.
      await expect(dialog.getByTestId('close-difference')).toContainText('Faltante de Q 150.00');
      await expect(dialog.getByTestId('close-above-limit')).toContainText('Q 0.00');
      await dialog.getByTestId('close-notes').getByRole('textbox').fill('Faltan Q150.00 (e2e)');
      await dialog.getByTestId('confirm-close').getByRole('button').click();

      await expect(
        page.getByText(
          `El cierre de la caja ${session.number} quedó pendiente de revisión: la diferencia de Q 150.00 supera el límite de Q 0.00.`
        )
      ).toBeVisible();
      await expect(page).toHaveURL(new RegExp(`/ventas/caja/${session.id}$`));
      await expect(page.getByTestId('session-status')).toHaveText('Pendiente de revisión');
      await expect(page.getByTestId('session-in-review')).toBeVisible();
      await expect(page.getByTestId('record-deposit')).toHaveCount(0);
      await expect(page.getByTestId('close-session')).toHaveCount(0);
      const counted = await sessionOf(page, session.id);
      expect(counted.status).toBe('EN_REVISION');
      expect(counted.closeEntry).toBeNull();
    } finally {
      if (sessionId) await reviewClose(treasury, sessionId, 'CONFIRM', 'Confirmado al terminar la prueba (e2e).');
      await closeOpenSessions(page);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});

test.describe('UC-POS-007 Review a close', () => {
  test('TC-POS-007-01 review on screen', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const treasury = await personPage(browser, USERS.treasury);
    const sales: SaleJson[] = [];
    let sessionId: string | null = null;
    await closeOpenSessions(page);
    try {
      const session = await openSession(page);
      sessionId = session.id;
      sales.push(await counterSale(page, 40));
      await closeCounted(page, session.id, sales[0].total - 15_000, 'Faltan Q150.00 (e2e)');

      // The cashier sees "Revisar cierre" disabled with the reason (BR-POS-007: who opened it does not review it).
      await page.goto(`/ventas/caja/${session.id}`);
      await expect(page.getByTestId('review-close').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('review-barred')).toHaveText('Usted abrió esta caja: debe revisarla otra persona.');

      // The treasurer (cash.read and cash.operate) confirms it: the difference posts on the count's date.
      await treasury.goto(`/ventas/caja/${session.id}`);
      await expect(treasury.getByTestId('session-status')).toHaveText('Pendiente de revisión');
      await treasury.getByTestId('review-close').getByRole('button').click();
      const dialog = treasury.getByRole('dialog');
      await expect(dialog.getByTestId('review-difference')).toHaveText('Faltante de Q 150.00');
      // GAP-SALES-03: the decision first; one primary whose label follows it; who bears a shortage only for the confirmation.
      await expect(dialog.getByTestId('review-bearer')).toHaveCount(0);
      await dialog.getByTestId('review-decision').getByRole('radio', { name: 'Confirmar el faltante' }).check();
      await dialog.getByTestId('review-reason').getByRole('textbox').fill('Recontado con la cajera: faltan Q150.00 (e2e).');
      // BR-POS-013 (slice 15b stage 4): a shortage's confirmation names who bears it; without it the dialog says so and sends nothing.
      await dialog.getByTestId('review-submit').getByRole('button', { name: 'Confirmar cierre' }).click();
      await expect(dialog.getByTestId('review-bearer')).toContainText('Elija quién asume el faltante.');
      await dialog.getByTestId('review-bearer').getByRole('radio', { name: 'Cajero' }).check();
      await dialog.getByTestId('review-submit').getByRole('button').click();

      await expect(
        treasury.getByText(new RegExp(`Cierre de la caja ${session.number} confirmado; se registró la partida EG-\\d{4}-\\d{6}\\.`))
      ).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(treasury.getByTestId('session-status')).toHaveText('Cerrada');
      await expect(treasury.getByTestId('session-close').getByTestId('close-difference')).toHaveText('Faltante de Q 150.00');
      await expect(treasury.getByTestId('session-reviewed')).toContainText('Recontado con la cajera');
      await expect(treasury.getByTestId('session-bearer')).toHaveText('Cajero');
      await expect(treasury.getByTestId('review-close')).toHaveCount(0);
      // UC-POS-001: "Faltante a cargo de" lists it among the cashiers' shortages.
      await treasury.goto('/ventas/caja/sesiones?cargo=CASHIER');
      await expect(treasury.locator(`tr[data-id="${session.id}"]`)).toBeVisible();
    } finally {
      if (sessionId) await reviewClose(treasury, sessionId, 'CONFIRM', 'Confirmado al terminar la prueba (e2e).');
      await closeOpenSessions(page);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });

  test('TC-POS-007-13 "Revisar" pressed twice while the limit is read opens one dialog', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const treasury = await personPage(browser, USERS.treasury);
    const sales: SaleJson[] = [];
    let sessionId: string | null = null;
    await closeOpenSessions(page);
    try {
      const session = await openSession(page);
      sessionId = session.id;
      sales.push(await counterSale(page, 40));
      await closeCounted(page, session.id, sales[0].total - 15_000, 'Faltan Q150.00 (e2e)');

      // A slow network, which the stack does not have, made with `page.route` (web/CLAUDE.md, "Tests").
      let reads = 0;
      await treasury.route('**/api/v1/cash-settings', async (route) => {
        reads += 1;
        await new Promise((resolve) => setTimeout(resolve, 600));
        await route.continue();
      });
      await treasury.goto(`/ventas/caja/${session.id}`);
      const review = treasury.getByTestId('review-close').getByRole('button');
      await review.dblclick();
      const dialog = treasury.getByRole('dialog');
      await expect(dialog.getByTestId('review-difference')).toHaveText('Faltante de Q 150.00');
      await expect(dialog).toHaveCount(1);
      expect(reads).toBe(1);

      // Cancelled, the button that opened it has the focus again.
      await treasury.keyboard.press('Escape');
      await expect(dialog).toHaveCount(0);
      await expect(review).toBeFocused();
    } finally {
      await treasury.unrouteAll({ behavior: 'ignoreErrors' });
      if (sessionId) await reviewClose(treasury, sessionId, 'CONFIRM', 'Confirmado al terminar la prueba (e2e).');
      await closeOpenSessions(page);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});

test.describe('UC-POS-009 Change the cash settings', () => {
  test('TC-POS-009-01 change on screen', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    try {
      await openMenuEntry(page, 'cash-sessions');
      // The seeds set the first company's limit at Q0.00 (slice 15b, D6).
      await expect(page.getByTestId('difference-limit')).toHaveText('Límite de diferencias: Q 0.00');

      for (const [typed, shown] of [
        ['50.00', '50.00'],
        ['100.00', '100.00']
      ]) {
        await page.getByTestId('change-limit').getByRole('button').click();
        const dialog = page.getByRole('dialog');
        await dialog.getByTestId('limit-amount').locator('input').fill(typed);
        await dialog.getByTestId('save-limit').getByRole('button').click();
        await expect(page.getByText(`Se guardó el límite de diferencias: Q ${shown}.`)).toBeVisible();
        await expect(dialog).toHaveCount(0);
        await expect(page.getByTestId('difference-limit')).toHaveText(`Límite de diferencias: Q ${shown}`);
      }

      // The treasurer reads the limit and cannot change it (no cash.configure).
      const treasury = await personPage(browser, USERS.treasury);
      await treasury.goto('/ventas/caja/sesiones');
      await expect(treasury.getByTestId('difference-limit')).toHaveText('Límite de diferencias: Q 100.00');
      await expect(treasury.getByTestId('change-limit')).toHaveCount(0);
    } finally {
      await setDifferenceLimit(page, SEEDED_LIMIT);
    }
  });
});

test.describe('UC-POS-006 Void a deposit', () => {
  test('TC-POS-006-01 void on screen', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const sales: SaleJson[] = [];
    await closeOpenSessions(page);
    try {
      const session = await openSession(page);
      sales.push(await counterSale(page, 4));
      const slip = freshSlip();
      await deposit(page, session.id, 1_000, slip);
      const expected = sales[0].total - 1_000;

      // Its author sees "Anular depósito" disabled with the reason (BR-APR-007).
      await page.goto(`/ventas/caja/${session.id}`);
      const mine = page.getByTestId('session-deposits').locator(`tr[data-slip="${slip}"]`);
      await expect(mine.getByTestId('void-deposit').getByRole('button')).toBeDisabled();
      await expect(mine.getByTestId('void-deposit-barred')).toHaveText('Usted registró este depósito: debe anularlo otra persona.');

      // The treasurer (cash.read and cash.operate) voids it.
      const treasury = await personPage(browser, USERS.treasury);
      await treasury.goto(`/ventas/caja/${session.id}`);
      await expect(figure(treasury, 'figure-expected')).toHaveText(`Q ${money(expected)}`);
      const row = treasury.getByTestId('session-deposits').locator(`tr[data-slip="${slip}"]`);
      await row.getByTestId('void-deposit').getByRole('button').click();
      await expect(treasury.getByRole('dialog')).toContainText(slip);
      await confirmDialog(treasury, 'Anular depósito', 'Se registró en la cuenta equivocada (e2e).');

      await expect(
        treasury.getByText(`Se anuló el depósito de Q 10.00; el efectivo esperado volvió a Q ${money(sales[0].total)}.`)
      ).toBeVisible();
      await expect(row.getByTestId('deposit-status')).toHaveText('Anulado');
      await expect(row.getByTestId('deposit-reversal')).toHaveText(/^RV-\d{4}-\d{6}$/);
      await expect(row.getByTestId('void-deposit')).toHaveCount(0);
      await expect(figure(treasury, 'figure-expected')).toHaveText(`Q ${money(sales[0].total)}`);
    } finally {
      await closeOpenSessions(page);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});

/**
 * A deposit of a closed session the spec closes balanced as the seeded cashier: a cash sale of four units and a deposit of Q10.00
 * made before the close (BR-POS-002). Answers the session, its deposit's slip and id, and the sales to void afterwards.
 */
async function closedSessionWithDeposit(
  cashier: Page
): Promise<{ sessionId: string; number: string; slip: string; depositId: string; sales: SaleJson[] }> {
  await closeOpenSessions(cashier);
  const session = await openSession(cashier);
  const sales = [await counterSale(cashier, 4)];
  const slip = freshSlip();
  const deposited = await deposit(cashier, session.id, 1_000, slip);
  await closeBalanced(cashier, session.id);
  const depositId = deposited.cashDeposits!.find((item) => item.slipReference === slip)!.id;
  return { sessionId: session.id, number: session.number, slip, depositId, sales };
}

test.describe('UC-POS-010 Correct a deposit of a closed session', () => {
  // Since slice 14e a new deposit is in transit, and a correction applies only to a deposit made before 14e (UC-POS-010 E7,
  // POS_DEPOSIT_IN_TRANSIT), which the e2e stack cannot make; the api tests keep UC-POS-010 and UC-POS-011 (PosDesk.legacy).
  test.skip('TC-POS-010-01 correction on screen', async ({ page, browser }) => {
    const cashier = await personPage(browser, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    let sessionId: string | null = null;
    const sales: SaleJson[] = [];
    try {
      const closed = await closedSessionWithDeposit(cashier);
      sessionId = closed.sessionId;
      sales.push(...closed.sales);

      // The treasurer (cash.read, cash.operate) opens the closed session and corrects the deposit: the bank credited Q1.00 less.
      await signIn(page, USERS.treasury);
      await page.goto(`/ventas/caja/${closed.sessionId}`);
      await expect(page.getByRole('heading', { name: closed.number, level: 1 })).toBeVisible();
      const row = page.getByTestId('session-deposits').locator(`tr[data-slip="${closed.slip}"]`);
      await expect(row.getByTestId('deposit-credited')).toHaveText(money(1_000));
      await row.getByTestId('correct-deposit').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog.getByTestId('correction-credited')).toHaveText(`Q ${money(1_000)}`);
      await dialog.getByRole('radio', { name: 'Se acreditó menos o nada' }).check();
      await dialog.getByTestId('correction-amount').locator('input').fill('1.00');
      await dialog.getByTestId('correction-reason').getByRole('textbox').fill('El banco acreditó Q9.00 de la boleta (e2e).');
      await expect(dialog.getByTestId('correction-after')).toContainText(`Q ${money(900)}`);
      await dialog.getByTestId('confirm-correction').getByRole('button').click();

      await expect(
        page.getByText(
          new RegExp(
            `Se registró la corrección del depósito con la partida EG-\\d{4}-\\d{6}; acreditado en su cuenta: Q ${money(900).replace('.', '\\.')}\\.`
          )
        )
      ).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(row.getByTestId('deposit-credited')).toHaveText(money(900));
      const corrections = page.locator(`[data-corrections-of="${closed.slip}"]`);
      const correction = corrections.getByTestId('correction');
      await expect(correction).toHaveCount(1);
      await expect(correction.getByTestId('correction-kind')).toHaveText('Faltante');
      await expect(correction.getByTestId('correction-amount')).toHaveText(`Q ${money(100)}`);
      await expect(correction.getByTestId('correction-status')).toHaveText('Registrada');
      await expect(correction.getByTestId('correction-entry')).toHaveText(/^EG-\d{4}-\d{6}$/);
      // The treasurer recorded it: "Anular corrección" shows disabled with the reason (UC-POS-011 E4).
      await expect(correction.getByTestId('void-correction').getByRole('button')).toBeDisabled();

      // The session's cashier sees "Corregir depósito" disabled with the reason (E5).
      await cashier.goto(`/ventas/caja/${closed.sessionId}`);
      const mine = cashier.getByTestId('session-deposits').locator(`tr[data-slip="${closed.slip}"]`);
      await expect(mine.getByTestId('correct-deposit').getByRole('button')).toBeDisabled();
      await expect(mine.getByTestId('correct-deposit-barred')).toHaveText(
        'Usted es el cajero de esta caja: debe corregir sus depósitos otra persona.'
      );

      // The auditor (cash.read only) sees the correction and no action.
      const auditor = await personPage(browser, USERS.auditor);
      await auditor.goto(`/ventas/caja/${closed.sessionId}`);
      const seen = auditor.locator(`[data-corrections-of="${closed.slip}"]`).getByTestId('correction');
      await expect(seen.getByTestId('correction-kind')).toHaveText('Faltante');
      await expect(
        auditor.getByTestId('session-deposits').locator(`tr[data-slip="${closed.slip}"]`).getByTestId('deposit-credited')
      ).toHaveText(money(900));
      await expect(auditor.getByTestId('correct-deposit')).toHaveCount(0);
      await expect(auditor.getByTestId('void-correction')).toHaveCount(0);
      await auditor.context().close();
    } finally {
      // The accountant voids the correction (neither its author nor the cashier); then the sales are voided after the close.
      await voidCorrections(accountant, sessionId);
      await closeOpenSessions(cashier);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
  // Since slice 14e a new deposit is in transit, and a correction applies only to a deposit made before 14e (UC-POS-010 E7,
  // POS_DEPOSIT_IN_TRANSIT), which the e2e stack cannot make; the api tests keep UC-POS-010 and UC-POS-011 (PosDesk.legacy).
  test.skip('TC-POS-010-24 a correction from a statement line on screen', async ({ page, browser }) => {
    // UC-POS-010 A1: the bank credited the deposit (on "BI Monetaria principal") in "BAC Monetaria quetzales", the reconciliation's
    // account (support/reconciliation.ts); the treasurer corrects it from that line of BAC's statement, which matches it at once.
    const cashier = await personPage(browser, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const accountant = await personPage(browser, USERS.contador);
    const reference = lineReference('DEP');
    let sessionId: string | null = null;
    const sales: SaleJson[] = [];
    await resetStatements(browser);
    try {
      const closed = await closedSessionWithDeposit(cashier);
      sessionId = closed.sessionId;
      sales.push(...closed.sales);
      await signIn(page, USERS.treasury);
      const statement = await importLines(page, [{ amount: 1_000, reference, description: `DEPOSITO ${closed.slip}` }]);
      await page.goto(`/tesoreria/conciliacion/${statement.id}`);
      const line = page.locator(`[data-testid="line"][data-reference="${reference}"]`);
      await line.getByTestId('correct-from-line').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: 'Corregir depósito de caja' })).toBeVisible();
      await pick(page, dialog, 'Sesión de caja (cerrada)', closed.number);
      await dialog.getByTestId('line-correction-deposit').locator('mat-form-field').click();
      await page.getByRole('option').filter({ hasText: closed.slip }).click();
      await expect(dialog.getByTestId('line-correction-kind')).toContainText(
        `Se acreditó en otra cuenta: la partida pasa Q ${money(1_000)}`
      );
      await dialog.getByTestId('line-correction-reason').getByRole('textbox').fill('El banco acreditó la boleta en BAC (e2e).');
      await dialog.getByTestId('save-line-correction').click();

      await expect(
        page.getByText(
          new RegExp(
            `Se registró la corrección del depósito ${closed.slip} con la partida [A-Z]{2}-\\d{4}-\\d{6} y se concilió con la línea\\.`
          )
        )
      ).toBeVisible();
      await expect(dialog).toHaveCount(0);
      await expect(line).toHaveCount(0);
      await page.getByTestId('tab-conciliadas').click();
      await expect(page).toHaveURL(/vista=conciliadas/);
      await expect(page.locator(`[data-testid="match-line"][data-reference="${reference}"]`)).toHaveCount(1);

      // The session's page shows the correction: the deposit no longer credits its own account.
      await page.goto(`/ventas/caja/${closed.sessionId}`);
      const correction = page.locator(`[data-corrections-of="${closed.slip}"]`).getByTestId('correction');
      await expect(correction).toHaveCount(1);
      await expect(correction.getByTestId('correction-kind')).toHaveText('Acreditado en otra cuenta');
      await expect(correction.getByTestId('correction-status')).toHaveText('Registrada');
      await expect(
        page.getByTestId('session-deposits').locator(`tr[data-slip="${closed.slip}"]`).getByTestId('deposit-credited')
      ).toHaveText(money(0));
    } finally {
      // The statement first (its match removed, the line discarded), then the correction voided by the accountant (neither its
      // author nor the cashier), then the sales after the close.
      await resetStatements(browser);
      await voidCorrections(accountant, sessionId);
      await closeOpenSessions(cashier);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});

test.describe('UC-POS-011 Void a deposit correction', () => {
  // Since slice 14e a new deposit is in transit, and a correction applies only to a deposit made before 14e (UC-POS-010 E7,
  // POS_DEPOSIT_IN_TRANSIT), which the e2e stack cannot make; the api tests keep UC-POS-010 and UC-POS-011 (PosDesk.legacy).
  test.skip('TC-POS-011-01 void on screen', async ({ page, browser }) => {
    const cashier = await personPage(browser, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const treasury = await personPage(browser, USERS.treasury);
    const accountant = await personPage(browser, USERS.contador);
    let sessionId: string | null = null;
    const sales: SaleJson[] = [];
    try {
      const closed = await closedSessionWithDeposit(cashier);
      sessionId = closed.sessionId;
      sales.push(...closed.sales);
      // The treasurer records a shortage of Q1.00 through the API.
      const recorded = await correctDeposit(treasury, closed.sessionId, closed.depositId, 'FALTANTE', 100, 'Faltante de prueba (e2e).');

      // The treasurer, its author, sees "Anular corrección" disabled with the reason.
      await treasury.goto(`/ventas/caja/${closed.sessionId}`);
      const theirs = treasury.locator(`[data-corrections-of="${closed.slip}"]`).getByTestId('correction');
      await expect(theirs.getByTestId('void-correction').getByRole('button')).toBeDisabled();
      await expect(theirs.getByTestId('void-correction-barred')).toHaveText('Usted registró esta corrección: debe anularla otra persona.');

      // The accountant (cash.read, cash.operate) voids it.
      await signIn(page, USERS.contador);
      await page.goto(`/ventas/caja/${closed.sessionId}`);
      const row = page.getByTestId('session-deposits').locator(`tr[data-slip="${closed.slip}"]`);
      await expect(row.getByTestId('deposit-credited')).toHaveText(money(900));
      const correction = page.locator(`[data-corrections-of="${closed.slip}"]`).getByTestId('correction');
      await correction.getByTestId('void-correction').getByRole('button').click();
      const dialog = page.getByRole('dialog');
      await expect(dialog).toContainText(recorded.entry.number);
      // The reason is one line: an input, not a text area (UC-POS-011 E3).
      await expect(dialog.locator('textarea')).toHaveCount(0);
      await confirmDialog(page, 'Anular corrección', 'El banco reversó su nota (e2e).');

      await expect(page.getByText(`Se anuló la corrección; acreditado en su cuenta: Q ${money(1_000)}.`)).toBeVisible();
      await expect(correction.getByTestId('correction-status')).toHaveText('Anulada');
      await expect(correction.getByTestId('correction-reversal')).toHaveText(/^RV-\d{4}-\d{6}$/);
      await expect(correction.getByTestId('void-correction')).toHaveCount(0);
      await expect(row.getByTestId('deposit-credited')).toHaveText(money(1_000));
    } finally {
      await voidCorrections(accountant, sessionId);
      await closeOpenSessions(cashier);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});
