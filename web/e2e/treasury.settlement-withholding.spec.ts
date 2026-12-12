import { type Page, expect, test } from '@playwright/test';
import { closeOpenSessions, counterSale } from './support/cash';
import { branchId } from './support/inventory';
import { importLines, lineReference, resetStatements, voidSettlements } from './support/reconciliation';
import { type SaleJson, SALE_BRANCH, ensureCashSession, money, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 14f stage 4 (UC-TRE-015, BR-TRE-014 as revised): the IVA a card processor withholds on a settlement. As in
// treasury.settlements.spec.ts, the seeded cashier sells by card at the counter through a session of their own, the treasurer imports
// the processor's payout line on "BAC Monetaria quetzales" and records the settlement from it; in `finally` the finance manager
// voids the settlement and the sale, the cashier's session is closed and the statement is discarded whole.

/** The commission the spec's processor keeps: Q1.75. */
const FEE = 175;

/** a × b / c rounded half up, on integers (the page's and the server's rounding). */
const mulDivHalfUp = (a: number, b: number, c: number): number => Number((BigInt(a) * BigInt(b) * 2n + BigInt(c)) / (2n * BigInt(c)));

/** The suggestion of the dialog: 15 % of the IVA inside the gross, each step half up (reconciliation-rules.ts). */
const suggestedWithholding = (gross: number): number => mulDivHalfUp(gross - mulDivHalfUp(gross, 10_000, 11_200), 1_500, 10_000);

test.describe('UC-TRE-015 Record a card settlement', () => {
  test('TC-TRE-015-14 the IVA withheld on screen', async ({ page, browser }) => {
    const reference = lineReference('RIV');
    let sale: SaleJson | null = null;
    let cashier: Page | null = null;
    await resetStatements(browser);
    await signIn(page, USERS.treasury);
    try {
      cashier = await personPage(browser, USERS.cashier);
      await ensureCashSession(cashier, await branchId(cashier, SALE_BRANCH));
      sale = await counterSale(cashier, 10, 'CARD');
      const withheld = suggestedWithholding(sale.total);
      expect(withheld).toBeGreaterThan(0);
      // The payout is the gross less the commission and the IVA the processor withheld (BR-TRE-014 as revised).
      const net = sale.total - FEE - withheld;
      const statement = await importLines(page, [{ amount: net, reference, description: `LIQUIDACION VISANET ${reference}` }]);

      await page.goto(`/tesoreria/conciliacion/${statement.id}`);
      await page.locator(`[data-testid="line"][data-reference="${reference}"]`).getByTestId('settle-from-line').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByRole('heading', { name: 'Registrar liquidación de tarjetas' })).toBeVisible();
      await dialog.getByLabel('Procesador', { exact: true }).fill('VisaNet');
      await dialog.getByLabel('Bruto').fill(money(sale.total));
      await dialog.getByLabel('Bruto').blur();
      // Without a withholding the whole difference reads as the commission; the suggestion is offered, never typed for the person.
      await expect(dialog.getByTestId('settlement-fee')).toContainText(`Q ${money(FEE + withheld)}`);
      await expect(dialog.getByTestId('settlement-vat-suggestion')).toContainText(`Q ${money(withheld)}`);
      await dialog.getByTestId('use-vat-suggestion').getByRole('button').click();
      await expect(dialog.getByTestId('settlement-vat-withheld').locator('input')).toHaveValue(money(withheld));
      await expect(dialog.getByTestId('settlement-fee')).toContainText(`Q ${money(FEE)}`);
      await expect(dialog.getByTestId('settlement-vat-withheld-total')).toHaveText(`Q ${money(withheld)}`);
      await dialog.getByTestId('save-settlement').click();

      await expect(page.getByText(/Se registró la liquidación IN-\d{4}-\d+\./)).toBeVisible();
      await expect(page.getByRole('heading', { name: `VisaNet ${reference}`, level: 1 })).toBeVisible();
      const data = page.getByTestId('settlement-data');
      await expect(data).toContainText('IVA retenido');
      await expect(data).toContainText(`Q ${money(withheld)}`);
      await expect(data).toContainText(`Q ${money(FEE)}`);

      // The list shows the withholding beside the commission.
      await page.goto('/tesoreria/liquidaciones');
      const row = page.getByTestId('settlements').locator(`tbody tr[data-reference="${reference}"]`);
      await expect(row.getByTestId('settlement-fee')).toHaveText(money(FEE));
      await expect(row.getByTestId('settlement-vat-withheld')).toHaveText(money(withheld));
      await expect(row.getByTestId('settlement-net')).toHaveText(money(net));
    } finally {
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
  });
});
