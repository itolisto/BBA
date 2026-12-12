import { type Browser, type Page, expect, test } from '@playwright/test';
import { type AccountJson, accountByCode, accountsOf, ensureYear, headers } from './support/api';
import { USERS, signIn } from './support/session';
import { WEB_URL } from './support/stack';

// A past year of its own (the periods specs use 2002), so the closing it posts touches no other spec's figures.
const YEAR = 2003;
const dialog = (page: Page) => page.locator('mat-dialog-container');

async function personIn(browser: Browser, email: string): Promise<Page> {
  const context = await browser.newContext({ baseURL: WEB_URL, locale: 'es-GT' });
  const other = await context.newPage();
  await signIn(other, email);
  return other;
}

/** An expense of the year, posted through the API on an account with no required dimension (the first the chart accepts). */
async function expenseOf(page: Page, concept: string): Promise<void> {
  const cash = await accountByCode(page, '111010101', 'ASSET');
  const candidates = (await accountsOf(page, 'EXPENSE')).filter(
    (account: AccountJson) => !account.requireCostCenter && !account.requireBusinessLine && !account.requireProject
  );
  for (const account of candidates) {
    const answer = await page.request.post('/api/v1/journal-entries', {
      data: {
        date: `${YEAR}-12-20`,
        concept,
        reference: null,
        lines: [
          { accountId: account.id, description: null, debit: 12500, credit: 0 },
          { accountId: cash.id, description: null, debit: 0, credit: 12500 }
        ]
      },
      headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
    });
    if (answer.ok()) return;
  }
  throw new Error('no expense account accepted the entry');
}

test.describe('UC-PER-010 Request a fiscal year closing entry', () => {
  test('TC-JRN-005-02 the page shows the preview; TC-PER-010-08 request; TC-PER-011-05 approve; TC-JRN-006 void', async ({ browser }) => {
    const admin = await personIn(browser, USERS.admin);
    const finance = await personIn(browser, USERS.finance);
    const accountant = await personIn(browser, USERS.contador);
    try {
      await ensureYear(admin, YEAR);
      await expenseOf(admin, `Cierre e2e ${Date.now()}`);

      // TC-JRN-005-02: the preview, then TC-PER-010-08: the request.
      await admin.goto(`/contabilidad/cierre-del-ejercicio?anio=${YEAR}`);
      await expect(admin.getByTestId('preview')).toBeVisible();
      await expect(admin.getByTestId('preview-net')).toContainText('Pérdida');
      await admin.getByTestId('year-close-request').click();
      await dialog(admin).getByRole('button', { name: 'Solicitar cierre' }).click();
      const pending = admin.locator('tr[data-status="PENDIENTE"]');
      await expect(pending).toBeVisible();
      // The requester decides nothing (BR-APR-002).
      await expect(admin.getByTestId('year-close-approve')).toHaveCount(0);

      // TC-PER-011-05: another holder approves; the entry is posted.
      await finance.goto(`/contabilidad/cierre-del-ejercicio?anio=${YEAR}`);
      await finance.getByTestId('year-close-approve').click();
      await dialog(finance).getByRole('button', { name: 'Aprobar y contabilizar' }).click();
      await expect(finance.locator('tr[data-status="CONTABILIZADO"]')).toBeVisible();
      await expect(finance.locator('tr[data-status="CONTABILIZADO"] a')).toContainText('CI-');
      // Neither the requester nor the approver voids it (BR-APR-007).
      await expect(finance.getByTestId('year-close-void')).toHaveCount(0);

      // A third holder voids it, so the spec runs again.
      await accountant.goto(`/contabilidad/cierre-del-ejercicio?anio=${YEAR}`);
      await accountant.getByTestId('year-close-void').click();
      await dialog(accountant).getByRole('textbox').fill('Prueba e2e');
      await dialog(accountant).getByRole('button', { name: 'Anular cierre' }).click();
      await expect(accountant.locator('tr[data-status="ANULADO"]').first()).toBeVisible();
    } finally {
      await admin.context().close();
      await finance.context().close();
      await accountant.context().close();
    }
  });
});
