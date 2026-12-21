import { expect, test } from '@playwright/test';
import { periodsOf } from './support/api';
import { USERS, signIn } from './support/session';
import { expectCurrentEntry, openMenuEntry } from './support/menu';

interface ControlsJson {
  year: number;
  today: string;
  periods: { month: number; status: 'OPEN' | 'CLOSED'; holds: number }[] | null;
  balanceCheck: {
    ranAt: string;
    status: string;
    rowsChecked: number | null;
    differences: number | null;
    stale: boolean;
    lastCompleted: { ranAt: string; status: string; rowsChecked: number; differences: number } | null;
  } | null;
  sales: { felPending: number; felPendingOldest: string | null; felRejected: number; since: string; voidPending: number } | null;
  bankStatements: { open: number; openBefore: number } | null;
}

test.describe('UC-REP-006 Control centre', () => {
  test('TC-REP-006-01 control centre on screen', async ({ page }) => {
    await signIn(page, USERS.contador);
    const real = (await (await page.request.get('/api/v1/reports/controls')).json()) as ControlsJson;
    // CONTADOR holds no bank.read: no bank statements' section (BR-REP-008), from the API itself.
    expect(real.bankStatements).toBeNull();
    expect(real.periods).not.toBeNull();

    // Two states the seeds and the e2e stack cannot reach: the weekly check runs only by its Sunday schedule (no run exists on a
    // fresh stack, and nothing triggers it over HTTP), and the stack's simulated certifier certifies every sale as it is issued, so
    // no sale stays pending certification. The real answer is patched with a run and a pending sale; the rest is the API's own.
    const ranAt = new Date(Date.now() - 2 * 60 * 60 * 1000).toISOString();
    await page.route('**/api/v1/reports/controls', async (route) => {
      const response = await route.fetch();
      const body = (await response.json()) as ControlsJson;
      body.balanceCheck = { ranAt, status: 'OK', rowsChecked: 4218, differences: 0, stale: false, lastCompleted: null };
      body.sales = { ...body.sales!, felPending: 1, felPendingOldest: body.today };
      await route.fulfill({ response, json: body });
    });

    await openMenuEntry(page, 'control-centre');
    await expect(page.getByRole('heading', { level: 1, name: 'Centro de control' })).toBeVisible();
    await expectCurrentEntry(page, 'control-centre');

    // The periods of the year with their states, as the periods screen has them (UC-PER-001).
    const periods = page.getByTestId('periods');
    await expect(periods.getByRole('heading', { name: `Períodos ${real.year}` })).toBeVisible();
    const stored = await periodsOf(page, real.year);
    await expect(periods.locator('tr[data-month]')).toHaveCount(stored.length);
    for (const period of stored) {
      await expect(periods.locator(`tr[data-month="${period.month}"]`)).toContainText(period.status === 'OPEN' ? 'Abierto' : 'Cerrado');
    }

    // The weekly check: "Sin diferencias" with the run's time and the balances it checked; not stale.
    const check = page.getByTestId('balance-check');
    await expect(check.getByTestId('check-status')).toHaveText('Sin diferencias');
    await expect(check.getByTestId('check-ran-at')).toContainText('Última ejecución');
    await expect(check.getByTestId('check-rows')).toHaveText('4,218 saldos revisados');
    await expect(check.getByTestId('check-stale')).toHaveCount(0);
    await expect(check.getByTestId('check-last-completed')).toHaveCount(0);

    // "Documentos en espera" with the sale, linking to the sales pending certification; a count of 0 reads "Ninguno".
    const waiting = page.getByTestId('waiting');
    const sale = waiting.locator('li[data-row="felPending"]');
    await expect(sale).toContainText('Ventas pendientes de certificar');
    await expect(sale.getByTestId('waiting-count')).toHaveText('1');
    if (real.sales!.voidPending === 0) {
      await expect(waiting.locator('li[data-row="voidPending"]').getByTestId('waiting-count')).toHaveText('Ninguno');
    }
    await expect(waiting.locator('li[data-row="bankStatements"]')).toHaveCount(0);
    await expect(page.locator('bba-controls-page').getByText('Estados de cuenta abiertos')).toHaveCount(0);
    await expect(sale.getByRole('link')).toHaveAttribute('href', '/ventas?fel=PENDIENTE');
    // The customers' round counts for any customer.read holder, but CONTADOR cannot open the approvals tray (UC-CLI-001 A5): count, no link.
    const customers = waiting.locator('li[data-row="approvals-CUSTOMER"]');
    await expect(customers).toContainText('Clientes en aprobación');
    await expect(customers.getByTestId('waiting-count')).toBeVisible();
    await expect(customers.getByRole('link')).toHaveCount(0);
  });
});
