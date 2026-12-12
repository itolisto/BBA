import { expect, test } from '@playwright/test';
import { headers, today } from './support/api';
import { branchId } from './support/inventory';
import {
  BUSINESS_LINE,
  COST_CENTER,
  CREDIT_CUSTOMER,
  SALE_BRANCH,
  customerByName,
  dimensionId,
  ensureCashSession,
  voidSales
} from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 15d stage 5 (UC-SAL-036 A3, BR-SAL-033 as revised): a credit note on a customer's advance. Written with the stage and not run
// in the lane's gate; the first run at the wave's end settles what it assumes (the seller holds `sale_note.create` and `cash.operate`,
// the finance user `sale.void`, and the seeded accounts include the CUSTOMER_ADVANCES role's).

test.describe('UC-SAL-036 A3 A credit note on a customer advance', () => {
  test('TC-SAL-036-40 on screen: an advance offers a credit note for an error or a discount only, up to its balance', async ({
    page,
    browser
  }) => {
    await signIn(page, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let advanceId: string | null = null;
    try {
      const customer = await customerByName(page, CREDIT_CUSTOMER);
      const branch = await branchId(page, SALE_BRANCH);
      await ensureCashSession(page, branch);
      const answer = await page.request.post('/api/v1/sales', {
        data: {
          kind: 'ANTICIPO',
          customerId: customer.id,
          saleDate: today(),
          branchId: branch,
          costCenterId: await dimensionId(page, 'cost-centers', COST_CENTER.code),
          businessLineId: await dimensionId(page, 'business-lines', BUSINESS_LINE.code),
          condition: 'CONTADO',
          receivedIn: { kind: 'CASH' },
          lines: [{ description: 'Anticipo de evento e2e', amount: 11200 }]
        },
        headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
      });
      expect(answer.status()).toBe(201);
      advanceId = ((await answer.json()) as { id: string }).id;

      // The advance's page offers "Crear nota de crédito"; the form allows the two reasons and the advance's whole balance.
      await page.goto(`/ventas/${advanceId}`);
      await page.getByTestId('create-credit-note').click();
      await expect(page).toHaveURL(new RegExp(`/nueva\\?venta=${advanceId}`));
      await expect(page.getByTestId('open-balance')).toContainText('112.00');
      await page.getByTestId('note-reason-kind').getByRole('combobox').click();
      await expect(page.getByRole('option')).toHaveCount(2);
    } finally {
      await voidSales(finance, [advanceId]);
      await finance.context().close();
    }
  });
});
