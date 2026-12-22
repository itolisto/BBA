import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { DEPOSIT_BANK, closeBalanced, closeOpenSessions, counterSale, deposit, freshSlip, openSession } from './support/cash';
import { importLines, lineReference, resetStatements } from './support/reconciliation';
import { type SaleJson, money, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

/**
 * "Depósitos en tránsito" (UC-POS-021..023, slice 14e). Since 14e a cash session's deposit waits in transit until treasury confirms
 * it with the bank's line. Each test makes its own deposit of Q10.00 (on DEPOSIT_BANK, "BI Monetaria principal") from a session the
 * seeded cashier closes balanced, and confirms it from a credit line imported into the reconciliation's account (BAC, which the bank
 * may credit instead, UC-POS-021). Afterwards the statement is reset, the confirmation voided by the administrator (neither its author
 * nor the cashier, BR-POS-015) and the sales voided after the close; the deposit stays in transit (a deposit is never deleted).
 */

const AMOUNT = 1_000;

async function depositInTransit(
  cashier: Page
): Promise<{ sessionId: string; number: string; slip: string; depositId: string; sales: SaleJson[] }> {
  await closeOpenSessions(cashier);
  const session = await openSession(cashier);
  const sales = [await counterSale(cashier, 4)];
  const slip = freshSlip();
  const deposited = await deposit(cashier, session.id, AMOUNT, slip);
  await closeBalanced(cashier, session.id);
  const depositId = deposited.cashDeposits!.find((item) => item.slipReference === slip)!.id;
  return { sessionId: session.id, number: session.number, slip, depositId, sales };
}

/** The live confirmation of [depositId], voided through the API as [page]'s user (UC-POS-022); nothing when there is none. */
async function voidConfirmation(page: Page, depositId: string | null): Promise<void> {
  if (!depositId) return;
  const list = await page.request.get('/api/v1/cash-deposits?status=CONFIRMADO&size=200');
  const items = ((await list.json()) as { items: { id: string; confirmation?: { id: string; version: number; status: string } }[] }).items;
  const confirmation = items.find((item) => item.id === depositId)?.confirmation;
  if (!confirmation || confirmation.status !== 'REGISTRADA') return;
  const answer = await page.request.post(`/api/v1/cash-deposit-confirmations/${confirmation.id}/void`, {
    data: { reason: 'Limpieza de la prueba e2e' },
    headers: await headers(page, { 'If-Match': `"${confirmation.version}"` })
  });
  if (!answer.ok()) throw new Error(`voiding the confirmation answered ${answer.status()}: ${await answer.text()}`);
}

test.describe('UC-POS-023 List deposits in transit', () => {
  test('TC-POS-023-02 the page', async ({ page, browser }) => {
    const cashier = await personPage(browser, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const sales: SaleJson[] = [];
    try {
      const made = await depositInTransit(cashier);
      sales.push(...made.sales);
      await signIn(page, USERS.treasury);
      await page.goto('/tesoreria/depositos-en-transito');
      await expect(page.getByRole('heading', { name: 'Depósitos en tránsito', level: 1 })).toBeVisible();
      const row = page.getByTestId('deposits').locator(`tr[data-slip="${made.slip}"]`);
      await expect(row.getByTestId('deposit-status')).toHaveText('En tránsito');
      await expect(row.getByTestId('deposit-age')).toHaveText('0 día(s)');
      await expect(row.getByTestId('deposit-amount')).toHaveText(money(AMOUNT));
      await expect(row).toContainText(made.number);
      await expect(row).toContainText(DEPOSIT_BANK);
      await expect(row.getByTestId('confirm-deposit')).toBeVisible();
      await expect(row.getByTestId('deposit-menu')).toBeVisible();
    } finally {
      await closeOpenSessions(cashier);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});

test.describe('UC-POS-021 Confirm a deposit in transit', () => {
  test('TC-POS-021-09 confirm on screen', async ({ page, browser }) => {
    const cashier = await personPage(browser, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const admin = await personPage(browser, USERS.admin);
    const reference = lineReference('TRN');
    let depositId: string | null = null;
    const sales: SaleJson[] = [];
    await resetStatements(browser);
    try {
      const made = await depositInTransit(cashier);
      depositId = made.depositId;
      sales.push(...made.sales);
      await signIn(page, USERS.treasury);
      await importLines(page, [{ amount: AMOUNT, reference, description: `DEPOSITO ${made.slip}` }]);
      await page.goto('/tesoreria/depositos-en-transito');
      const row = page.getByTestId('deposits').locator(`tr[data-slip="${made.slip}"]`);
      await row.getByTestId('confirm-deposit').getByRole('button').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: 'Confirmar depósito' })).toBeVisible();
      // The bank credited it in BAC: the account is changed, then the line picked.
      await dialog.getByTestId('confirm-bank-account').locator('mat-form-field').click();
      await page.getByRole('option').filter({ hasText: 'BAC Monetaria quetzales' }).click();
      await dialog.getByTestId('confirm-line-pick').locator('mat-form-field').click();
      await page.getByRole('option').filter({ hasText: reference }).click();
      await expect(dialog.getByTestId('confirm-difference')).toContainText(`diferencia Q ${money(0)}`);
      await dialog.getByTestId('save-confirmation').getByRole('button').click();

      await expect(page.getByText(new RegExp(`Depósito ${made.slip} confirmado con la partida TB-\\d{4}-\\d{6}\\.`))).toBeVisible();
      await expect(dialog).toHaveCount(0);
      // In transit by default, the deposit leaves the list; it reads "Confirmado" among the confirmed.
      await expect(row).toHaveCount(0);
      await page.goto('/tesoreria/depositos-en-transito?estado=CONFIRMADO');
      const confirmed = page.getByTestId('deposits').locator(`tr[data-slip="${made.slip}"]`);
      await expect(confirmed.getByTestId('deposit-status')).toHaveText('Confirmado');
      await expect(confirmed.getByTestId('deposit-entry')).toHaveText(/TB-\d{4}-\d{6}/);
      // The reconciliation shows the line matched.
      await page.goto('/tesoreria/conciliacion');
      const statements = await page.request.get('/api/v1/bank-statements?status=ABIERTO&size=50');
      const open = ((await statements.json()) as { items: { id: string; bankAccount: { name: string } }[] }).items;
      const bac = open.find((statement) => statement.bankAccount.name === 'BAC Monetaria quetzales')!;
      await page.goto(`/tesoreria/conciliacion/${bac.id}?vista=conciliadas`);
      await expect(page.locator(`[data-testid="match-line"][data-reference="${reference}"]`)).toHaveCount(1);
    } finally {
      // The statement first (its match removed, the line discarded), then the confirmation voided by the administrator, then the
      // sales after the close.
      await resetStatements(browser);
      await voidConfirmation(admin, depositId);
      await closeOpenSessions(cashier);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});

test.describe('UC-POS-022 Void a deposit confirmation', () => {
  test('TC-POS-022-04 void on screen', async ({ page, browser }) => {
    const cashier = await personPage(browser, USERS.cashier);
    const finance = await personPage(browser, USERS.finance);
    const treasury = await personPage(browser, USERS.treasury);
    const admin = await personPage(browser, USERS.admin);
    let depositId: string | null = null;
    const sales: SaleJson[] = [];
    try {
      const made = await depositInTransit(cashier);
      depositId = made.depositId;
      sales.push(...made.sales);
      // The treasurer records it never credited, the company bearing it, through the screen.
      await treasury.goto('/tesoreria/depositos-en-transito');
      const row = treasury.getByTestId('deposits').locator(`tr[data-slip="${made.slip}"]`);
      await row.getByTestId('deposit-menu').click();
      await treasury.getByTestId('unpaid-deposit').click();
      const dialog = treasury.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: 'Depósito sin acreditar' })).toBeVisible();
      await dialog.getByTestId('confirm-bearer').getByRole('radio', { name: 'La empresa' }).check();
      await dialog.getByTestId('confirm-reason').getByRole('textbox').fill('El banco no acreditó la boleta (e2e).');
      await dialog.getByTestId('save-confirmation').getByRole('button').click();
      await expect(treasury.getByText(new RegExp(`Depósito ${made.slip} confirmado con la partida EG-\\d{4}-\\d{6}\\.`))).toBeVisible();

      // Another user (the administrator) voids the confirmation: the deposit is in transit again.
      await signIn(page, USERS.admin);
      await page.goto('/tesoreria/depositos-en-transito?estado=CONFIRMADO');
      const confirmed = page.getByTestId('deposits').locator(`tr[data-slip="${made.slip}"]`);
      await confirmed.getByTestId('deposit-menu').click();
      await page.getByTestId('void-confirmation').click();
      const confirm = page.getByRole('dialog');
      await confirm.getByRole('textbox').fill('Confirmado por error (e2e).');
      await confirm.getByRole('button', { name: 'Anular confirmación' }).click();
      await expect(page.getByText(`Confirmación del depósito ${made.slip} anulada; el depósito vuelve a estar en tránsito.`)).toBeVisible();
      await page.goto('/tesoreria/depositos-en-transito');
      await expect(page.getByTestId('deposits').locator(`tr[data-slip="${made.slip}"]`).getByTestId('deposit-status')).toHaveText(
        'En tránsito'
      );
      depositId = null;
    } finally {
      await voidConfirmation(admin, depositId);
      await closeOpenSessions(cashier);
      await voidSales(
        finance,
        sales.map((sale) => sale.id)
      );
    }
  });
});
