import { expect, test } from '@playwright/test';
import { moneyText } from './support/association';
import {
  COLLECTION_PEOPLE,
  cancelLot,
  isLastDayOfMonth,
  issueLot,
  liveLoan,
  lotById,
  lotFile,
  releaseLoan,
  requestedOf,
  returnWorkbook,
  sendLot,
  uploadReturn,
  withPeople
} from './support/lots';

// The summary for HR inside "Descuentos para RR. HH." (UC-ASO-086; BR-ASO-026), on the real stack against the association (db/seeds/025,
// 200). The spec takes a loan whose payment is due this month, issues the month's lot, files a clean return that deducts Q 10.00 less
// than asked (with its reason) and applies the lot; the summary of the month then shows the lot as applied with the row's difference
// and reason. The month holds other specs' lots: only this lot's own article is read. An applied lot stands, so the loan is not put back.

const typedTotal = (cents: number): string => (cents / 100).toFixed(2);

test.describe('UC-ASO-086 The HR summary on screen', () => {
  test.skip(isLastDayOfMonth(), 'a payment due in the month needs a maturity after today, inside the month');

  test('TC-ASO-086-20 the summary of an applied lot, with its difference and its reason', async ({ browser }) => {
    await withPeople(browser, COLLECTION_PEOPLE, async (people) => {
      const live = await liveLoan(people, 'month');
      const operator = people.operator;
      const number = live.loan.loanNumber!;
      const lot = await issueLot(operator, live.month);
      let settled = false;
      try {
        const file = await lotFile(operator, lot);
        const asked = requestedOf(file);
        const requested = asked[number];
        const less = requested - 1000;
        const sent = await sendLot(operator, lot);
        const total = Object.entries(asked).reduce((sum, [loan, cents]) => sum + (loan === number ? less : cents), 0);
        const filed = await uploadReturn(
          operator,
          sent,
          returnWorkbook(file, { [number]: { amount: less, reason: 'Descuento parcial de prueba' } }),
          { total }
        );
        expect(filed.status, JSON.stringify(filed.body)).toBe(201);

        // Before the apply the summary still says where the figures come from: the return, not yet applied.
        await operator.goto(`/asociacion/descuentos?mes=${live.month}&vista=resumen`);
        await expect(operator.getByTestId('summary-panel')).toBeVisible();
        const article = operator.locator(`[data-testid="summary-lot"][data-lot="${lot.number}"]`);
        await expect(article).toHaveAttribute('data-source', 'RETURN');

        // Apply the lot on its page; the summary now comes from the payments the apply recorded.
        await operator.goto(`/asociacion/descuentos/${lot.id}`);
        await operator.getByTestId('apply').click();
        const dialog = operator.getByRole('dialog');
        await dialog.getByTestId('apply-total').locator('input').fill(typedTotal(total));
        await dialog.getByTestId('save-apply').click();
        await expect(dialog).toHaveCount(0);
        settled = true;
        await expect(operator.getByTestId('lot-status')).toHaveText('Aplicado');

        // The tab: the month's applied lot with this loan's row, its difference of Q 10.00 and its reason.
        await operator.goto(`/asociacion/descuentos?mes=${live.month}`);
        await operator.getByTestId('tab-resumen').click();
        await expect(operator).toHaveURL(/vista=resumen/);
        await expect(operator.getByTestId('summary-month')).toBeVisible();
        await expect(operator.getByTestId('summary-totals')).toBeVisible();
        const applied = operator.locator(`[data-testid="summary-lot"][data-lot="${lot.number}"]`);
        await expect(applied).toHaveAttribute('data-source', 'APPLIED');
        const row = applied.locator(`tr[data-loan="${number}"]`);
        await expect(row.getByTestId('row-deducted')).toContainText(moneyText(less, true));
        await expect(row).toHaveAttribute('data-difference', 'true');
        await expect(row.getByTestId('row-difference')).toContainText(moneyText(1000, true));
        await expect(row.getByTestId('row-reason')).toHaveText('Descuento parcial de prueba');

        // Another month with no lot says so, and the tab back is the lots' list.
        await operator.getByTestId('summary-next').click();
        await expect(operator).toHaveURL(/vista=resumen/);
        await expect(operator.getByTestId('summary-previous')).toBeVisible();
        await operator.getByTestId('tab-descuentos').click();
        await expect(operator).not.toHaveURL(/vista=resumen/);
      } finally {
        // An applied lot stands; any other is cancelled and the loan put back.
        if (!settled) {
          await cancelLot(people.operator, people.gerencia, await lotById(operator, lot.id));
          await releaseLoan(people, live);
        }
      }
    });
  });
});
