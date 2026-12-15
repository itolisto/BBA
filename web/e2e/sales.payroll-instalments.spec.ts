import { expect, test } from '@playwright/test';
import { branchId } from './support/inventory';
import { menuIds, openMenuEntry } from './support/menu';
import { SALE_BRANCH, SALE_SERVICE, customerByName, ensureCashSession, issueSale, voidSales } from './support/sales';
import { USERS } from './support/session';
import { personPage } from './support/suppliers';

/** The demo's associate, an invented person with credit (seed 110, segment SOCIO; db/seeds/README.md). */
const ASSOCIATE = 'Lucía Morales Ejemplo';

/**
 * "Cuotas de nómina" (slice 20f; UC-SAL-047, UC-SAL-048, BR-PRL-034): the seller issues a credit sale to the associate, which gets its
 * default plan of 5 instalments; the commercial manager opens the page, finds the row with its next instalment, changes the plan to 8
 * and sees 8 instalments left. Nothing is deducted (the deduction lands when a payroll run is closed, T-PRL P1, UC-PRL-049; none is here), so the sale is voided in `finally`. Written, not
 * yet run on the e2e stack (the parity sprint runs the whole suite at its end).
 */
test.describe('UC-SAL-047 List the payroll instalments', () => {
  test('TC-SAL-047-06 and TC-SAL-048-05 the associate sale on screen, its plan changed', async ({ browser }) => {
    const seller = await personPage(browser, USERS.sales);
    const commercial = await personPage(browser, USERS.commercial);
    const finance = await personPage(browser, USERS.finance);
    let id: string | null = null;
    try {
      const customer = await customerByName(seller, ASSOCIATE);
      // BR-SAL-024: an associate's credit sale is counted in the issuer's open cash session.
      await ensureCashSession(seller, await branchId(seller, SALE_BRANCH));
      const sale = await issueSale(seller, {
        customerId: customer.id,
        condition: 'CREDITO',
        lines: [{ code: SALE_SERVICE, units: 1 }]
      });
      id = sale.id;

      expect(await menuIds(commercial)).toContain('payroll-instalments');
      await openMenuEntry(commercial, 'payroll-instalments');
      await expect(commercial.getByTestId('instalments-table')).toBeVisible();
      const row = commercial.getByTestId('instalments-table').locator('tbody tr', { hasText: sale.number });
      await expect(row).toBeVisible();
      await expect(row.getByTestId('instalments-left')).toHaveText('5');
      await expect(row.getByTestId('next-instalment')).toContainText('Q');
      await expect(commercial.getByTestId('tile-due')).toBeVisible();

      // UC-SAL-048: "Cambiar plan" to 8 instalments.
      await row.getByTestId('change-plan').getByRole('button').click();
      const dialog = commercial.getByRole('dialog');
      await dialog.getByTestId('plan-instalments').getByRole('textbox').fill('8');
      await dialog.getByTestId('save-plan').getByRole('button').click();
      await expect(commercial.getByRole('dialog')).toHaveCount(0);
      await expect(row.getByTestId('instalments-left')).toHaveText('8');
    } finally {
      await voidSales(finance, [id]);
    }
  });
});
