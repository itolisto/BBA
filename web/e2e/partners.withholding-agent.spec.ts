import { type Page, expect, test } from '@playwright/test';
import { actOnCustomer, requestCustomer } from './support/customers';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 14f stage 4 (UC-CLI-004, BR-CLI-017, BR-CLI-004 as revised): the mark "Agente de retención de IVA" on a customer. Like the
// other customer specs it works in the second demo company, where a customer the spec requests stays (a customer is never deleted)
// and no count is asserted: the sales assistant requests it, the reviewer and the commercial manager validate and approve it.

/** The value beside [label] on the customer's "Fiscal" facts. */
const fiscalFact = (page: Page, label: string) =>
  page
    .getByTestId('fiscal')
    .locator('.pair')
    .filter({ has: page.locator('dt', { hasText: label }) })
    .locator('dd');

test.describe('UC-CLI-004 Change a customer', () => {
  test('TC-CLI-004-17 the IVA withholding agent mark on screen', async ({ page, browser }) => {
    await signIn(page, USERS.sales2);
    const customer = await requestCustomer(page, `Agente de retención ${Date.now()}`);
    const reviewer = await personPage(browser, USERS.salesReviewer2);
    const commercial = await personPage(browser, USERS.commercial2);
    try {
      await actOnCustomer(reviewer, customer.id, 'validate');
      await actOnCustomer(commercial, customer.id, 'approve');

      await page.goto(`/socios/clientes/${customer.id}`);
      await expect(page.getByTestId('customer-status')).toHaveText('Activo');
      await expect(fiscalFact(page, 'Agente de retención de IVA')).toHaveText('No');

      // Marking an approved customer is a sensitive change: the dialog warns before saving and the customer goes back to review.
      await page.getByTestId('edit').click();
      const dialog = page.locator('mat-dialog-container');
      await expect(dialog.getByTestId('restart-warning')).toHaveCount(0);
      await dialog.getByRole('switch', { name: 'Agente de retención de IVA' }).click();
      await expect(dialog.getByRole('switch', { name: 'Agente de retención de IVA' })).toBeChecked();
      await expect(dialog.getByTestId('restart-warning')).toBeVisible();
      await dialog.getByTestId('save-customer').click();
      await expect(page.getByText('Se guardó el cliente y quedó pendiente de revisión.')).toBeVisible();
      await expect(page.getByTestId('customer-status')).toHaveText('Pendiente de revisión');
      await expect(fiscalFact(page, 'Agente de retención de IVA')).toHaveText('Sí');
      await expect(page.getByTestId('history').locator('[data-round]')).toHaveCount(2);

      // Approved again, the customer is an active agent: its receipts may carry the IVA it withheld (UC-SAL-009 A6).
      await actOnCustomer(reviewer, customer.id, 'validate');
      await actOnCustomer(commercial, customer.id, 'approve');
      await page.reload();
      await expect(page.getByTestId('customer-status')).toHaveText('Activo');
      await expect(fiscalFact(page, 'Agente de retención de IVA')).toHaveText('Sí');
    } finally {
      await reviewer.context().close();
      await commercial.context().close();
    }
  });
});
