import { type Browser, type Page, expect, test } from '@playwright/test';
import { closeOpenSessions, counterSale } from './support/cash';
import {
  type LineJson,
  importLines,
  lineByReference,
  lineReference,
  recordSettlement,
  resetStatements,
  voidSettlements
} from './support/reconciliation';
import { type SaleJson, SALE_BRANCH, ensureCashSession, money, voidSales } from './support/sales';
import { branchId } from './support/inventory';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

// Increment 10a: the card settlements (UC-TRE-015..018). A settlement is recorded only from its payout line on an imported statement
// (the user's decision 2026-11-26), so each test sells by card at the counter (the seeded cashier, through a session of their own),
// imports the processor's payout line on "BAC Monetaria quetzales" (support/reconciliation.ts) and records the settlement from it.
// In `finally` the finance manager voids the settlement (which removes its match) and the sale, the cashier's session is closed
// (a card sale leaves no cash in it) and the statement is discarded whole.

/** The commission the specs' processor keeps: Q1.75. */
const FEE = 175;

/** A card sale of 10 units at the counter (UC-SAL-003 A11) as the seeded cashier, and its payout line, the sale's total less [FEE]. */
async function cardSaleAndPayout(
  browser: Browser,
  treasurer: Page,
  reference: string
): Promise<{ sale: SaleJson; cashier: Page; line: LineJson; statementId: string }> {
  const cashier = await personPage(browser, USERS.cashier);
  await ensureCashSession(cashier, await branchId(cashier, SALE_BRANCH));
  const sale = await counterSale(cashier, 10, 'CARD');
  const statement = await importLines(treasurer, [
    { amount: sale.total - FEE, reference, description: `LIQUIDACION VISANET ${reference}` }
  ]);
  return { sale, cashier, line: await lineByReference(treasurer, statement.id, reference), statementId: statement.id };
}

async function cleanUp(browser: Browser, reference: string, sale: SaleJson | null, cashier: Page | null): Promise<void> {
  await voidSettlements(browser, reference);
  const finance = await personPage(browser, USERS.finance);
  try {
    await voidSales(finance, [sale?.id ?? null]);
  } finally {
    await finance.context().close();
  }
  if (cashier) {
    await closeOpenSessions(cashier);
    await cashier.context().close();
  }
  await resetStatements(browser);
}

test.describe('UC-TRE-015 Record a card settlement', () => {
  test('TC-TRE-015-01 record on screen', async ({ page, browser }) => {
    const reference = lineReference('LIQ');
    let sale: SaleJson | null = null;
    let cashier: Page | null = null;
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const setup = await cardSaleAndPayout(browser, page, reference);
      sale = setup.sale;
      cashier = setup.cashier;
      await page.goto(`/tesoreria/conciliacion/${setup.statementId}`);
      const line = page.locator(`[data-testid="line"][data-reference="${reference}"]`);
      await line.getByTestId('settle-from-line').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: 'Registrar liquidación de tarjetas' })).toBeVisible();
      await expect(dialog.getByTestId('settlement-line')).toContainText(`Q ${money(sale.total - FEE)}`);
      await expect(dialog.getByLabel('Referencia del procesador')).toHaveValue(reference);
      // The card sales pending settlement are shown (the treasurer reads the reports and the chart, UC-TRE-016).
      await expect(dialog.getByTestId('settlement-available')).toBeVisible();
      await dialog.getByLabel('Procesador', { exact: true }).fill('VisaNet');
      await dialog.getByLabel('Bruto').fill(money(sale.total));
      await dialog.getByLabel('Bruto').blur();
      await expect(dialog.getByTestId('settlement-fee')).toContainText(`Q ${money(FEE)}`);
      await dialog.getByTestId('save-settlement').click();

      await expect(page.getByText(/Se registró la liquidación IN-\d{4}-\d+\./)).toBeVisible();
      await expect(page.getByRole('heading', { name: `VisaNet ${reference}`, level: 1 })).toBeVisible();
      await expect(page.getByTestId('settlement-status')).toHaveText('Registrada');
      await expect(page.getByTestId('settlement-data')).toContainText(`Q ${money(sale.total - FEE)}`);
      await expect(page.getByTestId('settlement-match')).toContainText('Conciliada en');

      // Its payout line is matched with the settlement's entry (BR-TRE-015).
      await page.getByTestId('statement-line-link').click();
      await page.getByTestId('tab-conciliadas').click();
      // The view is in the URL once the tab took the click (a click while the default view loads could be lost).
      await expect(page).toHaveURL(/vista=conciliadas/);
      await expect(page.locator(`[data-testid="match-line"][data-reference="${reference}"]`)).toHaveCount(1);
    } finally {
      await cleanUp(browser, reference, sale, cashier);
    }
  });
});

test.describe('UC-TRE-016 List card settlements', () => {
  test('TC-TRE-016-01 list on screen', async ({ page, browser }) => {
    const reference = lineReference('LST');
    let sale: SaleJson | null = null;
    let cashier: Page | null = null;
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const setup = await cardSaleAndPayout(browser, page, reference);
      sale = setup.sale;
      cashier = setup.cashier;
      const settlement = await recordSettlement(page, setup.line, { gross: sale.total, fee: FEE, reference });
      await openMenuEntry(page, 'card-settlements');
      await expect(page.getByRole('heading', { name: 'Liquidaciones de tarjetas', level: 1 })).toBeVisible();
      await expect(page.getByTestId('card-receivables')).toBeVisible();
      const row = page.getByTestId('settlements').locator(`tbody tr[data-reference="${reference}"]`);
      await expect(row).toHaveCount(1);
      await expect(row.getByTestId('settlement-gross')).toHaveText(money(sale.total));
      await expect(row.getByTestId('settlement-fee')).toHaveText(money(FEE));
      await expect(row.getByTestId('settlement-net')).toHaveText(money(sale.total - FEE));
      await expect(row.getByTestId('settlement-status')).toHaveText('Registrada');
      await row.getByTestId('settlement-link').click();
      await expect(page).toHaveURL(new RegExp(`/tesoreria/liquidaciones/${settlement.id}`));
      await expect(page.getByRole('heading', { name: `VisaNet ${reference}`, level: 1 })).toBeVisible();
    } finally {
      await cleanUp(browser, reference, sale, cashier);
    }
  });
});

test.describe('UC-TRE-017 See a card settlement', () => {
  // The treasurer records settlements and holds no `bank_movement.void`, so the "disabled for its recorder" state is the
  // administrator's, who holds both: the administrator records this one and sees the void disabled with the reason.
  test('TC-TRE-017-01 page on screen', async ({ page, browser }) => {
    const reference = lineReference('PAG');
    let sale: SaleJson | null = null;
    let cashier: Page | null = null;
    await resetStatements(browser);
    await signIn(page, USERS.admin);
    try {
      const setup = await cardSaleAndPayout(browser, page, reference);
      sale = setup.sale;
      cashier = setup.cashier;
      const settlement = await recordSettlement(page, setup.line, { gross: sale.total, fee: FEE, reference });
      await page.goto(`/tesoreria/liquidaciones/${settlement.id}`);
      await expect(page.getByTestId('settlement-data')).toContainText(`Q ${money(sale.total)}`);
      await expect(page.getByTestId('entry-link')).toHaveText(settlement.entry.number);
      await expect(page.getByTestId('void-settlement').getByRole('button')).toBeDisabled();
      await expect(page.getByTestId('void-barred')).toContainText('Usted registró esta liquidación: debe anularla otra persona.');

      const treasurer = await personPage(browser, USERS.treasury);
      await treasurer.goto(`/tesoreria/liquidaciones/${settlement.id}`);
      await expect(treasurer.getByTestId('settlement-status')).toHaveText('Registrada');
      await expect(treasurer.getByTestId('entry-number')).toHaveText(settlement.entry.number);
      await expect(treasurer.getByTestId('void-settlement')).toHaveCount(0);
      await treasurer.context().close();

      const finance = await personPage(browser, USERS.finance);
      await finance.goto(`/tesoreria/liquidaciones/${settlement.id}`);
      await expect(finance.getByTestId('void-settlement').getByRole('button')).toBeEnabled();
      await finance.context().close();
    } finally {
      await cleanUp(browser, reference, sale, cashier);
    }
  });
});

test.describe('UC-TRE-018 Void a card settlement', () => {
  test('TC-TRE-018-01 void on screen', async ({ page, browser }) => {
    const reference = lineReference('ANU');
    let sale: SaleJson | null = null;
    let cashier: Page | null = null;
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      const setup = await cardSaleAndPayout(browser, page, reference);
      sale = setup.sale;
      cashier = setup.cashier;
      const settlement = await recordSettlement(page, setup.line, { gross: sale.total, fee: FEE, reference });
      const finance = await personPage(browser, USERS.finance);
      await finance.goto(`/tesoreria/liquidaciones/${settlement.id}`);
      await finance.getByTestId('void-settlement').click();
      const dialog = finance.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: `¿Anular la liquidación ${reference}?` })).toBeVisible();
      await dialog.getByLabel('Motivo de la anulación').fill('Bruto equivocado');
      await dialog.getByRole('button', { name: 'Anular' }).click();
      await expect(finance.getByText('Se anuló la liquidación.')).toBeVisible();
      await expect(finance.getByTestId('settlement-status')).toHaveText('Anulada');
      await expect(finance.getByTestId('reversal-link')).toHaveText(/RV-\d{4}-\d+/);
      await expect(finance.getByTestId('settlement-match')).toHaveText('Sin conciliar');

      await finance.goto('/tesoreria/liquidaciones');
      await expect(
        finance.getByTestId('settlements').locator(`tbody tr[data-reference="${reference}"]`).getByTestId('settlement-status')
      ).toHaveText('Anulada');
      await finance.context().close();
    } finally {
      await cleanUp(browser, reference, sale, cashier);
    }
  });
});
