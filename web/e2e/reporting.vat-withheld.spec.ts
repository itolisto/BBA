import { expect, test } from '@playwright/test';
import { todayGT } from './support/purchase-orders';
import { money } from './support/sales';
import { USERS, signIn } from './support/session';
import { openMenuEntry } from './support/menu';

interface VatWithheldJson {
  items: { reference: string; certificateNumber: string | null; amount: number }[];
  totals: { receipts: number; cardSettlements: number; total: number };
}

// The page reads what the API answers for the month (UC-REP-026): the spec compares the totals strip and, when the month holds
// withholdings (other specs' agent receipts or settlements), the first row, with the API's own answer; it changes no data.

test.describe('UC-REP-026 IVA withheld from the company', () => {
  test('TC-REP-026-03 the page and its CSV', async ({ page }) => {
    await signIn(page, USERS.contador);
    await openMenuEntry(page, 'vat-withheld');
    await expect(page).toHaveURL(/\/reportes\/retenciones-iva-recibidas/);
    await expect(page.getByRole('heading', { name: 'Retenciones de IVA recibidas' })).toBeVisible();
    const month = todayGT().slice(0, 7);
    const answer = (await (await page.request.get(`/api/v1/reports/vat-withheld?month=${month}`)).json()) as VatWithheldJson;
    const totals = page.getByTestId('vat-withheld-totals');
    await expect(totals.getByTestId('total-receipts')).toContainText(money(answer.totals.receipts));
    await expect(totals.getByTestId('total-card-settlements')).toContainText(money(answer.totals.cardSettlements));
    await expect(totals.getByTestId('total')).toContainText(money(answer.totals.total));
    if (answer.items.length === 0) {
      await expect(page.getByTestId('vat-withheld-empty')).toContainText('Sin retenciones de IVA en el mes.');
    } else {
      const first = page.getByTestId('vat-withheld').locator('tbody tr').first();
      await expect(first).toHaveAttribute('data-reference', answer.items[0].reference);
      await expect(first.getByTestId('row-amount')).toContainText(money(answer.items[0].amount));
    }
    const download = page.waitForEvent('download');
    await page.getByRole('button', { name: 'Descargar CSV' }).click();
    expect((await download).suggestedFilename()).toBe(`retenciones-iva-recibidas-${month}.csv`);
  });
});
