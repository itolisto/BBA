import { type Page, expect, test } from '@playwright/test';
import { choose } from './support/inventory';
import { actOnSat, satIdOf } from './support/isr';
import { confirmDialog, todayGT } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { payingBankId } from './support/supplier-payments';
import { personPage } from './support/suppliers';

// Slice 14h. Another tax paid to SAT (UC-PAY-020 A1, BR-PAY-030): the treasurer (tesoreria@) prepares "Otros impuestos", IVA of the
// month before today's, Q100.00 from the paying bank account; the finance manager (finanzas@) opens it and sees the tax's one line
// and no withholdings table. In `finally` the finance manager rejects it: nothing was posted and no withholding was touched.

interface TypeView {
  kind: string;
  taxType: string | null;
  account: { code: string; name: string } | null;
}

/** The month before today's, as the API writes it (`YYYY-MM`). */
function previousMonth(): string {
  const [year, month] = todayGT().slice(0, 7).split('-').map(Number);
  return month === 1 ? `${year - 1}-12` : `${year}-${String(month - 1).padStart(2, '0')}`;
}

/** The paying bank account's option as the selects write it. */
async function bankOption(page: Page): Promise<string> {
  const answer = await page.request.get(`/api/v1/bank-accounts/${await payingBankId(page)}`);
  const bank = (await answer.json()) as { name: string; bankName: string; accountNumber: string };
  return `${bank.name} · ${bank.bankName} ${bank.accountNumber}`;
}

test.describe('UC-PAY-020 Prepare a payment to SAT', () => {
  test('TC-PAY-020-08 another tax on screen (A1)', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    const finance = await personPage(browser, USERS.finance);
    const ids: string[] = [];
    try {
      const types = (await (await page.request.get(`/api/v1/sat-payment-types?date=${todayGT()}`)).json()) as { items: TypeView[] };
      const vat = types.items.find((item) => item.taxType === 'IVA');
      expect(vat?.account).toBeTruthy();
      const month = previousMonth();
      const monthText = `${month.slice(5, 7)}/${month.slice(0, 4)}`;

      await page.goto('/compras/pagos-sat/nuevo');
      await choose(page, page.getByTestId('sat-kind'), 'Otros impuestos');
      await expect(page.getByTestId('sat-tax-type').getByRole('combobox')).toContainText('IVA por pagar');
      await expect(page.getByTestId('sat-tax-month').getByRole('combobox')).toContainText(monthText);
      await expect(page.getByTestId('sat-account').getByRole('combobox')).toContainText(vat!.account!.code);
      await expect(page.getByTestId('sat-withholdings')).toHaveCount(0);
      await page.getByTestId('sat-amount').locator('input').fill('100.00');
      await choose(page, page.getByTestId('sat-bank'), await bankOption(page));
      await page.getByTestId('send-sat-payment').click();
      await confirmDialog(page, 'Enviar a aprobación');

      await expect(page.getByText('El pago a SAT se envió a aprobación.')).toBeVisible();
      await expect(page).toHaveURL(/\/compras\/pagos-sat\/[0-9a-f-]{36}$/);
      const id = satIdOf(page.url());
      if (id) ids.push(id);
      await expect(page.getByTestId('sat-status')).toHaveText('Pendiente de aprobación');
      await expect(page.getByTestId('sat-data')).toContainText('IVA por pagar');
      await expect(page.getByTestId('sat-data')).toContainText(monthText);
      await expect(page.getByTestId('sat-tax-line')).toContainText(vat!.account!.code);
      await expect(page.getByTestId('sat-total')).toHaveText('Q 100.00');

      // The finance manager sees the tax's line and no withholdings table.
      await finance.goto(`/compras/pagos-sat/${id}`);
      await expect(finance.getByTestId('sat-tax-line')).toContainText(vat!.account!.code);
      await expect(finance.getByTestId('sat-lines')).toHaveCount(0);
      await expect(finance.getByTestId('approve')).toBeVisible();

      // The list says which tax it pays.
      await finance.goto('/compras/pagos-sat?estado=todos');
      const row = finance.getByTestId('sat-payments').locator(`tbody tr[data-id="${id}"]`);
      await expect(row.getByTestId('sat-concept')).toHaveText('IVA por pagar');
    } finally {
      for (const id of ids) await actOnSat(finance, id, 'reject');
    }
  });
});
