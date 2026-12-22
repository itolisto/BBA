import { readFileSync } from 'node:fs';
import { type Page, expect, test } from '@playwright/test';
import { moneyText, recordPayroll, setInstruction } from './support/association';
import { withPeople } from './support/credit';
import { todayGt, typedDate } from './support/loans';
import { COLLECTION_PEOPLE, liveLoan, releaseLoan } from './support/lots';

// The member's statement and its phone-width view (UC-ASO-083, 084; BR-ASO-030, BR-ASO-034), on the real stack against the association
// (db/seeds/025, 200). The spec takes a member of its own with a payroll savings record dated today (Q 500.00 ordinary, Q 300.00 employer)
// and a loan paid out today (`liveLoan`, put back in `finally`), then reads the statement as the operator: the figures are the API's, the
// paper is the browser's print of the page (the dialog is stood in for), and the copy is the self-contained HTML the server renders.

/** Stands in for the browser's print dialog, so a spec counts the prints and then looks at the paper layout (`emulateMedia`). */
async function stubPrint(page: Page): Promise<void> {
  await page.addInitScript(() => {
    const paper = window as unknown as { __prints: number };
    paper.__prints = 0;
    window.print = () => {
      paper.__prints++;
    };
  });
}
const prints = (page: Page): Promise<number> => page.evaluate(() => (window as unknown as { __prints: number }).__prints);

test.describe('UC-ASO-083 UC-ASO-084 The statement on screen', () => {
  test('TC-ASO-083-20 the statement, its date and its print, TC-ASO-084-20 the copy', async ({ browser }) => {
    await withPeople(browser, COLLECTION_PEOPLE, async (people) => {
      const live = await liveLoan(people);
      const operator = people.operator;
      try {
        await setInstruction(operator, live.member);
        const saving = await recordPayroll(operator, live.member, todayGt());
        const savingsTotal = saving.ordinary + saving.extraordinary + saving.employer;
        await stubPrint(operator);

        // The member's page links to the statement, as at today: the member's block, the totals, the savings and the loan.
        await operator.goto(`/asociacion/socios/${live.member.id}`);
        await operator.getByTestId('member-statement').click();
        await expect(operator).toHaveURL(new RegExp(`/asociacion/estado-de-cuenta/${live.member.id}$`));
        await expect(operator.getByRole('heading', { name: 'Estado de cuenta', level: 1 })).toBeVisible();
        const statement = operator.getByTestId('statement');
        await expect(statement).toBeVisible();
        await expect(operator.getByTestId('statement-member')).toContainText(live.member.name);
        await expect(operator.getByTestId('statement-member')).toContainText(live.member.number);
        await expect(operator.getByTestId('statement-asof')).toContainText(typedDate(todayGt()));
        await expect(operator.getByTestId('statement-totals')).toContainText(moneyText(savingsTotal, true));
        await expect(operator.getByTestId('statement-totals')).toContainText(moneyText(live.loan.amount, true));
        const savingRow = operator.getByTestId('savings-items').locator(`tr[data-number="${saving.number}"]`);
        await expect(savingRow).toContainText(moneyText(saving.ordinary, true));
        await expect(savingRow).toContainText(moneyText(savingsTotal, true));
        const loan = operator.locator(`[data-testid="statement-loan"][data-loan="${live.loan.loanNumber}"]`);
        await expect(loan).toBeVisible();
        await expect(loan).toContainText(moneyText(live.loan.amount, true));
        await expect(loan.getByTestId('loan-next').locator('tr[data-number="1"]')).toContainText(
          moneyText(live.loan.plan!.instalments[0].payment, true)
        );

        // As at a past date, before anything of the member existed: neither the savings nor the loan.
        await operator.getByLabel('A la fecha').fill('15/01/2026');
        await operator.getByLabel('A la fecha').blur();
        await expect(operator).toHaveURL(/fecha=2026-01-15/);
        await expect(operator.getByTestId('savings-empty')).toBeVisible();
        await expect(operator.getByTestId('loans-empty')).toBeVisible();
        await expect(operator.getByTestId('statement-asof')).toContainText('15/01/2026');
        await operator.goto(`/asociacion/estado-de-cuenta/${live.member.id}`);
        await expect(operator.getByTestId('savings-items').locator(`tr[data-number="${saving.number}"]`)).toBeVisible();

        // "Imprimir / PDF" is the browser's print; on paper only the statement and its heading remain.
        await expect(operator.getByTestId('print').getByRole('button')).toHaveText(/Imprimir \/ PDF/);
        await operator.getByTestId('print').click();
        expect(await prints(operator)).toBe(1);
        await operator.emulateMedia({ media: 'print' });
        await expect(operator.getByTestId('print-head')).toContainText('Estado de cuenta del asociado');
        await expect(operator.getByTestId('statement')).toBeVisible();
        await expect(operator.getByTestId('statement-date')).toBeHidden();
        await expect(operator.getByTestId('copy')).toBeHidden();
        await operator.emulateMedia({ media: 'screen' });

        // The copy: one self-contained HTML file named for the member and the date, with no script and no account.
        const downloading = operator.waitForEvent('download');
        await operator.getByTestId('copy').click();
        const download = await downloading;
        expect(download.suggestedFilename()).toBe(`estado-de-cuenta-${live.member.number}-${todayGt()}.html`);
        const html = readFileSync(await download.path(), 'utf8');
        expect(html).toContain(live.member.number);
        expect(html).toContain(live.loan.loanNumber!);
        expect(html).not.toContain('<script');
      } finally {
        await releaseLoan(people, live);
      }
    });
  });

  test('TC-ASO-083-21 the phone view, 430 px wide, shows the same data', async ({ browser }) => {
    await withPeople(browser, COLLECTION_PEOPLE, async (people) => {
      const live = await liveLoan(people);
      const operator = people.operator;
      try {
        await setInstruction(operator, live.member);
        const saving = await recordPayroll(operator, live.member, todayGt());
        const savingsTotal = saving.ordinary + saving.extraordinary + saving.employer;

        await operator.setViewportSize({ width: 430, height: 900 });
        await operator.goto(`/asociacion/consulta-movil/${live.member.id}`);
        await expect(operator.getByRole('heading', { name: 'Consulta móvil del asociado', level: 1 })).toBeVisible();
        const phone = operator.getByTestId('phone-statement');
        await expect(phone).toBeVisible();
        expect((await phone.boundingBox())!.width).toBeLessThanOrEqual(430);
        await expect(operator.getByTestId('phone-member')).toHaveText(live.member.name);
        await expect(operator.getByTestId('phone-savings-total')).toHaveText(moneyText(savingsTotal, true));
        await expect(operator.getByTestId('phone-loan-balance')).toHaveText(moneyText(live.loan.amount, true));
        await expect(operator.getByTestId('phone-savings').locator(`li[data-number="${saving.number}"]`)).toBeVisible();
        await expect(operator.locator(`[data-testid="phone-loan"][data-loan="${live.loan.loanNumber}"]`)).toBeVisible();
        // No member sign-in and no link to send: the page offers the staff's own print and copy only.
        await expect(operator.getByTestId('copy')).toBeVisible();
        await expect(operator.getByRole('link', { name: /enviar|compartir/i })).toHaveCount(0);
      } finally {
        await releaseLoan(people, live);
      }
    });
  });
});
