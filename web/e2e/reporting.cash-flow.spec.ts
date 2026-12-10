import { expect, test } from '@playwright/test';
import { type EntryJson, postEntry, today, voidEntry } from './support/api';
import { activityNet, cashFlowOf, postLoan } from './support/cash-flow';
import { postIncome } from './support/income';
import { openMenuEntry } from './support/menu';
import { money } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 18e: the cash-flow statement (UC-FIN-011) and the movements behind a figure (UC-FIN-012). The accountant posts three entries
// today on the cash, a cash sale, a payment to a supplier and a loan, and the spec reads the statement through the API before and
// after, so it asserts what its own entries add and compares the screen with the API's figures instead of fixed totals. The finance
// manager voids the three in `finally` (an entry's author cannot void it, BR-APR-007); an entry and its reversal net to zero.

test.describe('UC-FIN-011 The cash-flow statement', () => {
  test('TC-FIN-011-01 the statement on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const entries: EntryJson[] = [];
    const [year, month] = today().split('-').map(Number);
    try {
      const before = await cashFlowOf(page, year, month);
      const stamp = Date.now();
      entries.push(await postIncome(page, `e2e flujo venta ${stamp}`, [{ branchId: null, cents: 100_000 }]));
      entries.push(await postEntry(page, `e2e flujo pago ${stamp}`));
      const loan = await postLoan(page, `e2e flujo préstamo ${stamp}`, 500_000);
      entries.push(loan);
      const after = await cashFlowOf(page, year, month);
      // 1,000.00 in from the sale and 125.00 out to the supplier are operating; the loan's 5,000.00 is financing.
      expect(activityNet(after, month, 'OPERACION') - activityNet(before, month, 'OPERACION')).toBe(100_000 - 12_500);
      expect(activityNet(after, month, 'FINANCIAMIENTO') - activityNet(before, month, 'FINANCIAMIENTO')).toBe(500_000);

      await openMenuEntry(page, 'cash-flow-statement');
      await expect(page).toHaveURL(/\/reportes\/flujo-de-efectivo/);
      await expect(page.getByRole('heading', { name: 'Estado de flujo de efectivo', level: 1 })).toBeVisible();
      await expect(page.locator('[data-menu="cash-flow-statement"]')).toHaveAttribute('aria-current', 'page');
      await expect(page.getByTestId('preliminary')).toHaveText('Preliminar');
      await expect(page.getByTestId('cash-check')).toHaveText('Cuadra con Caja y bancos');

      // The three activities, each a figure for this month equal to the API's; opening and closing cash of the month.
      const table = page.getByTestId('cash-flow');
      for (const activity of ['OPERACION', 'INVERSION', 'FINANCIAMIENTO']) {
        const row = table.locator(`tr[data-key="${activity}"]`);
        await expect(row.locator(`td[data-month="${month}"]`)).toHaveText(money(activityNet(after, month, activity)));
      }
      await expect(table.locator('tr[data-key="OPERACION"]')).toContainText('Actividades de operación');
      await expect(table.locator('tr[data-key="INVERSION"]')).toContainText('Actividades de inversión');
      await expect(table.locator('tr[data-key="FINANCIAMIENTO"]')).toContainText('Actividades de financiamiento');
      const current = after.months.find((entry) => entry.month === month)!;
      await expect(table.locator('tr[data-key="opening"] td[data-month="' + month + '"]')).toHaveText(money(current.opening));
      await expect(table.locator('tr[data-key="closing"] td[data-month="' + month + '"]')).toHaveText(money(current.closing));

      // The loan's rubro, "Capital de préstamo", and a figure that opens the movements behind it (UC-FIN-012).
      await page.getByTestId(`figure-FINANCIAMIENTO-${month}`).click();
      await expect(page.getByTestId('lines-title')).toHaveText('Actividades de financiamiento');
      await expect(page.getByTestId('lines-net')).toHaveText(money(activityNet(after, month, 'FINANCIAMIENTO')));
      await expect(page.getByTestId('lines-list').locator(`[data-entry="${loan.number}"]`)).toContainText('Banco Internacional');
      await page.getByTestId('lines-direction').getByRole('button', { name: 'Solo salidas' }).click();
      await expect(page.getByTestId('lines-direction').getByRole('button', { name: 'Solo salidas' })).toHaveAttribute(
        'aria-pressed',
        'true'
      );
      await expect(page.getByTestId('lines-outflow')).toBeVisible();
      await page.keyboard.press('Escape');
      await expect(page.getByTestId('lines-title')).toHaveCount(0);

      // The gross view adds each rubro's inflows and outflows, and stays in the URL.
      await page.getByTestId('gross').getByRole('switch').click();
      await expect(page).toHaveURL(/detalle=1/);
      await expect(table.locator('tr[data-key$=":IN"]').first()).toBeVisible();
      await expect(table.locator('tr[data-key$=":OUT"]').first()).toBeVisible();

      // On paper: the heading with the company, the title and the note that it is preliminary; no filters.
      await page.emulateMedia({ media: 'print' });
      await expect(page.getByTestId('print-head')).toBeVisible();
      await expect(page.getByTestId('print-head')).toContainText('Estado de flujo de efectivo');
      await expect(page.getByTestId('print-head')).toContainText('PRELIMINAR');
      await expect(page.getByRole('search')).toBeHidden();
    } finally {
      await page.emulateMedia({ media: 'screen' });
      for (const entry of entries) await voidEntry(finance, entry, 'Limpieza de la prueba e2e');
    }
  });
});
