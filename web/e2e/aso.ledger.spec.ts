import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { moneyText } from './support/association';
import { withPeople } from './support/credit';
import {
  ACCOUNTS,
  LEDGER_PEOPLE,
  type LedgerPeople,
  chooseAccount,
  movementOf,
  postableSaving,
  queueUrl,
  voidPosting
} from './support/ledger';
import { loanById } from './support/loans';
import { COLLECTION_PEOPLE, liveLoan, recordPayment, releaseLoan, voidPayment } from './support/lots';
import { openMenuEntry } from './support/menu';

// "Integración contable" (UC-ASO-080..082; BR-ASO-029), on the real stack against the association (db/seeds/025, 200). A movement is
// a savings record, a manual payment or an applied lot; each spec records its own through the API as a fresh member's, dated today
// (the seeded 2026 months are open), and finds it by its number: the queue is shared by every spec and holds the other specs' records,
// so it is read for this month and one kind, and nothing here counts it. The seeds set no default for the ordinary savings account or
// for a counterpart, so the accountant chooses both (311 "Aportaciones de Socios" and 1110101 "Caja General"). The accountant posts, the
// administrator voids: the poster never voids (BR-APR-007), and the auditor reads and does neither.

const row = (page: Page, number: string) => page.getByTestId('postings').locator(`tr[data-number="${number}"]`);

/** Waits for the queue to load, which is its table or its empty state. */
async function loaded(page: Page): Promise<void> {
  await expect(page.getByRole('heading', { name: 'Integración contable', level: 1 })).toBeVisible();
  await expect(
    page.getByTestId('postings').or(page.getByTestId('ledger-empty')).or(page.getByText('Ningún resultado coincide'))
  ).toBeVisible();
}

test.describe('UC-ASO-080 UC-ASO-081 UC-ASO-082 The ledger integration on screen', () => {
  test('TC-ASO-080-20 the queue, TC-ASO-081-30 posting and TC-ASO-082-20 the void', async ({ browser }) => {
    await withPeople(browser, LEDGER_PEOPLE, async (people: LedgerPeople) => {
      const { saving } = await postableSaving(people.operator);
      const { accountant, admin, auditor } = people;
      const total = saving.ordinary + saving.extraordinary + saving.employer;

      // The auditor reads the queue with its proposed lines and has no "Contabilizar".
      await auditor.goto(await queueUrl(auditor, 'pendientes', 'SAVING', saving.number));
      await loaded(auditor);
      await expect(row(auditor, saving.number)).toBeVisible();
      await expect(row(auditor, saving.number).getByTestId('movement-total')).toHaveText(moneyText(total, true));
      await expect(row(auditor, saving.number).locator('li[data-role="SAVINGS_ORDINARY"]')).toContainText(moneyText(saving.ordinary, true));
      await expect(row(auditor, saving.number).locator('li[data-role="COUNTERPART"]')).toContainText(moneyText(total, true));
      await expect(auditor.getByTestId('post')).toHaveCount(0);

      // The accountant opens the entry from the menu and the prepare form: accounts only, the entry balanced.
      await accountant.goto('/asociacion');
      await openMenuEntry(accountant, 'asoc-ledger');
      await accountant.goto(await queueUrl(accountant, 'pendientes', 'SAVING', saving.number));
      await loaded(accountant);
      await row(accountant, saving.number).getByTestId('post').getByRole('button').click();
      const dialog = accountant.getByRole('dialog');
      await expect(dialog.getByTestId('post-summary')).toContainText(saving.number);
      await expect(dialog.getByTestId('post-balance')).toContainText(`debe ${moneyText(total, true)}, haber ${moneyText(total, true)}`);
      // No amount, no date: only pickers for the lines that may change.
      await expect(dialog.getByTestId('account-ordinaryAccountId')).toBeVisible();
      await expect(dialog.getByTestId('account-counterpartAccountId')).toBeVisible();

      // The dialog opens with no account list over the form (no picker has the focus).
      await expect(accountant.getByRole('option')).toHaveCount(0);

      // Without the accounts the form does not go: each picker asks for its account.
      await dialog.getByTestId('save-post').getByRole('button').click();
      await expect(dialog.getByText('Este campo es obligatorio.').first()).toBeVisible();
      await chooseAccount(accountant, 'ordinaryAccountId', ACCOUNTS.ordinary);
      await chooseAccount(accountant, 'counterpartAccountId', ACCOUNTS.counterpart);
      await dialog.getByTestId('save-post').getByRole('button').click();
      await expect(dialog).toHaveCount(0);

      // The movement leaves the queue and is in "Contabilizadas" with its entry, the accounts it posted to and who posted it.
      await expect(row(accountant, saving.number)).toHaveCount(0);
      await accountant.goto(await queueUrl(accountant, 'contabilizadas', 'SAVING', saving.number));
      await loaded(accountant);
      const posted = row(accountant, saving.number);
      await expect(posted).toHaveAttribute('data-state', 'POSTED');
      await expect(posted.getByTestId('movement-entry')).toContainText('Partida');
      await expect(posted.getByTestId('movement-entry')).toContainText('por usted');
      // A posted row lists the entry's own lines, which carry no role: by side and account (the counterpart debits, the savings credit).
      await expect(posted.locator('li[data-side="DEBIT"]')).toHaveCount(1);
      await expect(posted.locator('li[data-side="DEBIT"]')).toContainText(ACCOUNTS.counterpart);
      await expect(posted.locator('li[data-side="DEBIT"]')).toContainText(moneyText(total, true));
      await expect(posted.locator('li[data-side="CREDIT"]').filter({ hasText: ACCOUNTS.ordinary })).toContainText(
        moneyText(saving.ordinary, true)
      );

      // The poster cannot undo it: the button is off and says why, and the server refuses the same call (BR-APR-007).
      await expect(posted.getByTestId('void').getByRole('button')).toBeDisabled();
      await expect(posted.getByTestId('void-barred')).toContainText('debe anularla otra persona');
      const movement = await movementOf(accountant, 'SAVING', saving.number, 'POSTED');
      const refused = await accountant.request.post(`/api/v1/association/postings/SAVING/${movement.id}/void`, {
        headers: await headers(accountant, { 'If-Match': `"${movement.version}"` }),
        data: { reason: 'Intento del mismo usuario' }
      });
      expect(refused.status()).toBe(422);
      expect(((await refused.json()) as { code: string }).code).toBe('JRN_VOID_BY_AUTHOR');

      // Another person undoes it with a reason: the entry is reversed and the movement is back in the queue.
      await admin.goto(await queueUrl(admin, 'contabilizadas', 'SAVING', saving.number));
      await loaded(admin);
      await row(admin, saving.number).getByTestId('void').getByRole('button').click();
      const confirm = admin.getByRole('dialog');
      const undo = confirm.getByRole('button', { name: 'Anular contabilización' });
      // The reason is required and the button stays enabled (UX-1): pressed without it, the field says so and nothing is voided.
      await expect(undo).toBeEnabled();
      await undo.click();
      await expect(confirm.getByText('Este campo es obligatorio.')).toBeVisible();
      await expect(confirm).toBeVisible();
      await confirm.getByLabel('Motivo').fill('Contabilizado con la cuenta equivocada');
      await undo.click();
      await expect(confirm).toHaveCount(0);
      await expect(row(admin, saving.number)).toHaveCount(0);
      await admin.goto(await queueUrl(admin, 'pendientes', 'SAVING', saving.number));
      await loaded(admin);
      await expect(row(admin, saving.number)).toHaveAttribute('data-state', 'UNPOSTED');
      await expect(row(admin, saving.number).getByTestId('post')).toBeVisible();
    });
  });

  test('TC-ASO-081-31 a payment: the capital line is the loan account and cannot be changed', async ({ browser }) => {
    await withPeople(browser, { ...COLLECTION_PEOPLE, ...LEDGER_PEOPLE }, async (people) => {
      const live = await liveLoan(people);
      const payment = await recordPayment(people.admin, live.loan, 'ABONO_CAPITAL', 50_000);
      try {
        const accountant = people.accountant;
        await accountant.goto(await queueUrl(accountant, 'pendientes', 'PAYMENT', payment.number));
        await loaded(accountant);
        const queued = row(accountant, payment.number);
        await expect(queued).toContainText(live.loan.loanNumber!);
        await expect(queued.locator('li[data-role="CAPITAL"]')).toContainText('cuenta fija');
        await expect(queued.locator('li[data-role="CAPITAL"]')).toContainText(moneyText(payment.capital, true));

        // The form has no picker for the capital: it is shown, and the counterpart is the one account to choose.
        await queued.getByTestId('post').getByRole('button').click();
        const dialog = accountant.getByRole('dialog');
        await expect(dialog.getByTestId('fixed-account')).toHaveCount(1);
        await expect(dialog.getByTestId('account-counterpartAccountId')).toBeVisible();
        await expect(dialog.getByTestId('account-ordinaryAccountId')).toHaveCount(0);
        await chooseAccount(accountant, 'counterpartAccountId', ACCOUNTS.counterpart);
        await dialog.getByTestId('save-post').getByRole('button').click();
        await expect(dialog).toHaveCount(0);
        await expect(row(accountant, payment.number)).toHaveCount(0);

        // A posted payment is not voided at its source: its posting is undone first (by another person), as the screen says.
        const movement = await movementOf(accountant, 'PAYMENT', payment.number, 'POSTED');
        expect(movement.entry?.number).toBeTruthy();
        await voidPosting(people.admin, movement);
      } finally {
        // Back to `AUTORIZADO`: a payment that is still posted is undone first, then voided as the accountant, then the disbursement.
        const posted = await movementOf(people.admin, 'PAYMENT', payment.number, 'POSTED').catch(() => null);
        if (posted) await voidPosting(people.admin, posted);
        await voidPayment(people.accountant, {
          id: payment.id,
          version: (await versionOf(people.admin, live.loan.id, payment.id)) ?? payment.version
        });
        await releaseLoan(people, live);
      }
    });
  });
});

/** The payment's current version, which moved when its posting was made and undone (UC-ASO-081: the record's version rises). */
async function versionOf(page: Page, loanId: string, paymentId: string): Promise<number | null> {
  const loan = await loanById(page, loanId);
  return loan.payments?.find((item) => item.id === paymentId)?.version ?? null;
}
