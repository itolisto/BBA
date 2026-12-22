import { type Locator, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { closeCounted, closeOpenSessions, counterSale, openSession, reviewClose, sessionOf } from './support/cash';
import { loseFirstAnswer } from './support/lost-answer';
import { openMenuEntry } from './support/menu';
import { type SaleJson, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

/** A repayment's fields the spec reads (UC-POS-018). */
interface RepaymentJson {
  id: string;
  number: string;
  status: string;
  amount: number;
  version: number;
}

/** The open session of [page]'s user at the sale branch: the one already open (another spec's), or a new one this spec closes after. */
async function ownSession(page: Page, branch: string): Promise<{ id: string; opened: boolean }> {
  const answer = await page.request.get('/api/v1/cash-sessions?mine=true&status=ABIERTA&size=1');
  const open = ((await answer.json()) as { items: { id: string }[] }).items[0];
  if (open) return { id: open.id, opened: false };
  return { id: (await openSession(page, 0, branch)).id, opened: true };
}

/** The repayments still registered (UC-POS-018). */
async function registered(page: Page): Promise<RepaymentJson[]> {
  const answer = await page.request.get('/api/v1/cash-shortage-repayments?size=200&status=REGISTRADO');
  expect(answer.status()).toBe(200);
  return ((await answer.json()) as { items: RepaymentJson[] }).items;
}

/** What the seeded cashier owes now (UC-POS-020). */
async function debtOf(page: Page): Promise<{ cashierId: string; owed: number }> {
  const answer = await page.request.get('/api/v1/cash-shortages');
  expect(answer.status()).toBe(200);
  const found = ((await answer.json()) as { items: { cashier: { id: string; name: string }; balance: number }[] }).items.find((item) =>
    item.cashier.name.startsWith('Cajera Demo')
  );
  if (!found) throw new Error('the seeded cashier owes nothing');
  return { cashierId: found.cashier.id, owed: found.balance };
}

/** "Registrar reintegro" on "Faltantes de cajeros", filled with Q10.00 of what the seeded cashier owes, not yet saved. */
async function fillRepayment(page: Page, reason: string): Promise<Locator> {
  await page.getByTestId('new-repayment').getByRole('button').click();
  const dialog = page.getByRole('dialog');
  await dialog.getByTestId('repayment-cashier').getByRole('combobox').click();
  await page
    .getByRole('option', { name: /Cajera Demo/ })
    .first()
    .click();
  await expect(dialog.getByTestId('repayment-owed')).toContainText('Debe Q');
  await dialog.getByTestId('repayment-amount').locator('input').fill('10.00');
  await dialog.getByTestId('repayment-reason').getByRole('textbox').fill(reason);
  return dialog;
}

/** UC-POS-019 through the API as [page]'s user, when the repayment is still registered: a `finally` can always call it. */
async function voidRepayment(page: Page, number: string | null): Promise<void> {
  if (!number) return;
  const answer = await page.request.get('/api/v1/cash-shortage-repayments?size=200&status=REGISTRADO');
  const found = ((await answer.json()) as { items: RepaymentJson[] }).items.find((item) => item.number === number);
  if (!found) return;
  const voided = await page.request.post(`/api/v1/cash-shortage-repayments/${found.id}/void`, {
    data: { reason: 'Anulado al terminar la prueba (e2e).' },
    headers: await headers(page, { 'If-Match': `"${found.version}"` })
  });
  if (!voided.ok()) throw new Error(`voiding ${number} answered ${voided.status()}: ${await voided.text()}`);
}

/**
 * "Faltantes de cajeros" (slice 15b stage 5; UC-POS-017..020, BR-POS-014) in the first demo company: the cashier closes short, the
 * treasurer puts the shortage on the cashier at the review, then records a partial repayment into the treasurer's own open session
 * on the page and sees "Anular" barred for its author; the administrator voids it in `finally`. A close and a review are never
 * undone, so the cashier's balance only grows run after run: the spec reads it before and compares with that.
 */
test.describe('UC-POS-017 Record a cashier shortage repayment', () => {
  test('TC-POS-017-09 repayment on screen', async ({ page, browser }) => {
    await signIn(page, USERS.cashier);
    const treasury = await personPage(browser, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    const finance = await personPage(browser, USERS.finance);
    const sales: SaleJson[] = [];
    let recorded: string | null = null;
    let own: { id: string; opened: boolean } | null = null;
    await closeOpenSessions(page);
    try {
      // A shortage of Q25.00 the reviewer puts on the cashier (BR-POS-013).
      const session = await openSession(page);
      sales.push(await counterSale(page, 40));
      await closeCounted(page, session.id, sales[0].total - 2_500, 'Faltan Q25.00 (e2e)');
      await reviewClose(treasury, session.id, 'CONFIRM', 'Recontado: el faltante es de la cajera (e2e).', 'CASHIER');
      expect((await sessionOf(treasury, session.id)).status).toBe('CERRADA');

      // The cashier's row on "Faltantes de cajeros".
      // The treasurer reads no stock: 0101's id comes from the cashier's session.
      own = await ownSession(treasury, session.branch.id);
      await openMenuEntry(treasury, 'cash-shortages');
      await expect(treasury.getByTestId('shortage-balances')).toBeVisible();
      const row = treasury.getByTestId('shortage-balances').locator('tbody tr', { hasText: 'Cajera Demo' }).first();
      await expect(row.getByTestId('balance-cell')).toBeVisible();

      // "Registrar reintegro": Q10.00 of what the cashier owes, into the treasurer's own session.
      const dialog = await fillRepayment(treasury, 'Primer abono (e2e)');
      await dialog.getByTestId('confirm-repayment').getByRole('button').click();
      const toast = treasury.getByText(/Reintegro RF-\d{4}-\d{6} de Q 10\.00 registrado\./);
      await expect(toast).toBeVisible();
      recorded = (await toast.textContent())?.match(/RF-\d{4}-\d{6}/)?.[0] ?? null;
      await expect(dialog).toHaveCount(0);

      // Listed, registered, with its entry; its author sees "Anular" disabled (BR-APR-007).
      const listed = treasury.getByTestId('shortage-repayments').locator(`tr[data-number="${recorded}"]`);
      await expect(listed.getByTestId('repayment-status')).toHaveText('Registrado');
      await expect(listed.getByTestId('void-repayment').getByRole('button')).toBeDisabled();

      // The treasurer's session counts it (BR-POS-014).
      await treasury.goto(`/ventas/caja/${own.id}`);
      await expect(treasury.getByTestId('figure-repayments')).toContainText('Q 10.00');
    } finally {
      await voidRepayment(admin, recorded);
      if (own?.opened) await closeOpenSessions(treasury);
      await closeOpenSessions(page);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });

  test('TC-POS-017-11 repayment whose answer is lost, saved again, is recorded once', async ({ page, browser }) => {
    test.setTimeout(90_000);
    await signIn(page, USERS.cashier);
    const treasury = await personPage(browser, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    const finance = await personPage(browser, USERS.finance);
    const sales: SaleJson[] = [];
    let own: { id: string; opened: boolean } | null = null;
    await closeOpenSessions(page);
    const before = new Set((await registered(admin)).map((item) => item.id));
    const recorded = async () => (await registered(admin)).filter((item) => !before.has(item.id));
    try {
      const session = await openSession(page);
      sales.push(await counterSale(page, 40));
      await closeCounted(page, session.id, sales[0].total - 2_500, 'Faltan Q25.00 (e2e)');
      await reviewClose(treasury, session.id, 'CONFIRM', 'Recontado: el faltante es de la cajera (e2e).', 'CASHIER');
      own = await ownSession(treasury, session.branch.id);
      await openMenuEntry(treasury, 'cash-shortages');

      const dialog = await fillRepayment(treasury, 'Abono (e2e)');
      const keys = await loseFirstAnswer(treasury, '/api/v1/cash-shortage-repayments');
      const save = dialog.getByTestId('confirm-repayment').getByRole('button');
      await save.click();
      await expect(dialog.getByTestId('repayment-failure')).toBeVisible();
      await save.click();
      await expect(dialog).toHaveCount(0);
      expect(await recorded()).toHaveLength(1);
      expect(keys).toHaveLength(2);
      expect(keys[1]).toBe(keys[0]);
    } finally {
      for (const item of await recorded()) await voidRepayment(admin, item.number);
      if (own?.opened) await closeOpenSessions(treasury);
      await closeOpenSessions(page);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });

  test('TC-POS-017-12 repayment refused, corrected and saved again, is recorded once', async ({ page, browser }) => {
    test.setTimeout(90_000);
    await signIn(page, USERS.cashier);
    const treasury = await personPage(browser, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    const finance = await personPage(browser, USERS.finance);
    const sales: SaleJson[] = [];
    let own: { id: string; opened: boolean } | null = null;
    await closeOpenSessions(page);
    const before = new Set((await registered(admin)).map((item) => item.id));
    const recorded = async () => (await registered(admin)).filter((item) => !before.has(item.id));
    try {
      const session = await openSession(page);
      sales.push(await counterSale(page, 40));
      await closeCounted(page, session.id, sales[0].total - 2_500, 'Faltan Q25.00 (e2e)');
      await reviewClose(treasury, session.id, 'CONFIRM', 'Recontado: el faltante es de la cajera (e2e).', 'CASHIER');
      own = await ownSession(treasury, session.branch.id);
      await openMenuEntry(treasury, 'cash-shortages');
      const dialog = await fillRepayment(treasury, 'Abono corregido (e2e)');

      // All of what the page read as owed; Q1.00 of it is repaid elsewhere before the save, so the API refuses it (E5).
      const debt = await debtOf(treasury);
      const amount = dialog.getByTestId('repayment-amount').locator('input');
      await amount.fill((debt.owed / 100).toFixed(2));
      const elsewhere = await treasury.request.post('/api/v1/cash-shortage-repayments', {
        data: { cashierId: debt.cashierId, sessionId: own.id, amount: 100 },
        headers: await headers(treasury, { 'Idempotency-Key': crypto.randomUUID() })
      });
      expect(elsewhere.status()).toBe(201);
      const answers: { status: number; key: string }[] = [];
      treasury.on('response', (answer) => {
        if (answer.request().method() === 'POST' && new URL(answer.url()).pathname === '/api/v1/cash-shortage-repayments')
          answers.push({ status: answer.status(), key: answer.request().headers()['idempotency-key'] });
      });
      const save = dialog.getByTestId('confirm-repayment').getByRole('button');
      await save.click();
      await expect(dialog.getByTestId('repayment-failure')).toContainText('El reintegro supera lo que el cajero debe');

      await amount.fill('10.00');
      await save.click();
      await expect(dialog).toHaveCount(0);
      expect(answers.map((answer) => answer.status)).toEqual([422, 201]);
      expect(answers[1].key).toBe(answers[0].key);
      expect((await recorded()).map((item) => item.amount).sort((a, b) => a - b)).toEqual([100, 1_000]);
    } finally {
      for (const item of await recorded()) await voidRepayment(admin, item.number);
      if (own?.opened) await closeOpenSessions(treasury);
      await closeOpenSessions(page);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});
