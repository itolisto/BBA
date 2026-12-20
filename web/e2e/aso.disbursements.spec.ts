import { type Locator, type Page, expect, test } from '@playwright/test';
import { moneyText, memberById } from './support/association';
import {
  BANK,
  CREDIT_PEOPLE,
  RECEIVABLE,
  type DisbursementJson,
  bankAccountId,
  receivableAccountId,
  creditAuthorised,
  disburseByCheque,
  freshCheque,
  voidDisbursement,
  withPeople
} from './support/credit';
import { headers } from './support/api';
import { loanById } from './support/loans';
import { openMenuEntry } from './support/menu';
import { USERS } from './support/session';

// "Desembolso de préstamos" (UC-ASO-052, 053, 054, 056), Treasury's second entry for the association, on the real stack (db/seeds/025,
// 105, 200). The treasurer (`tesoreria3`) records, the accountant (`contador3`) voids and reads the account number masked; neither signed
// the release (`presidencia3` and `tesoreriajd3` did, BR-ASO-021). A disbursement needs its planned date to be today or earlier, so every
// loan here is quoted for today (`creditAuthorised`). A spec reads its own order through the member it made (`?socio=`) and puts back
// what it recorded: it voids it in `finally` as another person. A spec that records nothing leaves its loan `AUTORIZADO` (the demo sets
// no `LOAN_*` default account, so every disbursement names its receivable account, RECEIVABLE).

const PEOPLE = { ...CREDIT_PEOPLE, treasurer: USERS.asoTreasury, accountant: USERS.asoAccountant };
const INDUSTRIAL = `${BANK.industrial} · Banco Industrial`;
const RECEIVABLE_LABEL = `${RECEIVABLE.code} · ${RECEIVABLE.name}`;
const BAC = `${BANK.bac} · BAC Credomatic`;

const orderRow = (page: Page, orderNumber: string): Locator => page.getByTestId('orders').locator(`tr[data-order="${orderNumber}"]`);

async function openTreasury(page: Page, query = ''): Promise<void> {
  await page.goto(`/asociacion/desembolsos${query}`);
  await expect(page.getByRole('heading', { name: 'Desembolso de préstamos', level: 1 })).toBeVisible();
}

async function pick(page: Page, field: Locator, option: string): Promise<void> {
  await field.getByRole('combobox').click();
  await page.getByRole('option', { name: option, exact: true }).click();
}

/** Stands in for the browser's print dialog, so a spec counts the prints (as the loans' spec does). */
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

/** The disbursement the screen just recorded: the answer of its `POST`, with the version a void needs. */
const recorded = (page: Page): Promise<DisbursementJson> =>
  page
    .waitForResponse((answer) => answer.url().endsWith('/api/v1/association/disbursements') && answer.request().method() === 'POST')
    .then((answer) => answer.json() as Promise<DisbursementJson>);

test.describe('UC-ASO-052 UC-ASO-056 The orders', () => {
  test('TC-ASO-052-07 the orders with their payee: the number whole for the treasurer, masked for the accountant', async ({ browser }) => {
    await withPeople(browser, PEOPLE, async (people) => {
      const { loan, member } = await creditAuthorised(people, { bank: 'verified' });
      const account = (await memberById(people.operator, member.id)).bank!.accountNumber;
      // The entry is in Tesorería for who holds `association_disbursement.read`.
      await openMenuEntry(people.treasurer, 'asoc-disbursements');
      await expect(people.treasurer.getByRole('heading', { name: 'Desembolso de préstamos', level: 1 })).toBeVisible();
      await openTreasury(people.treasurer, `?socio=${member.id}`);
      const row = orderRow(people.treasurer, loan.orderNumber!);
      await expect(row.getByTestId('order-member')).toContainText(member.name);
      await expect(row.getByTestId('order-amount')).toHaveText(moneyText(loan.amount, true));
      await expect(row.getByTestId('order-payee-state')).toHaveText('Verificados');
      // The treasurer needs the whole number to make a transfer (`association_member.bank_read`).
      await expect(row.getByTestId('order-payee')).toContainText(account);
      await expect(row.getByTestId('record')).toBeVisible();

      // The accountant reads the same order with the number masked, and has nothing to record.
      await openTreasury(people.accountant, `?socio=${member.id}`);
      const masked = orderRow(people.accountant, loan.orderNumber!);
      await expect(masked.getByTestId('order-payee')).toContainText('****');
      await expect(masked.getByTestId('order-payee')).not.toContainText(account);
      await expect(masked.getByTestId('record')).toHaveCount(0);
    });
  });

  test('TC-ASO-056-07 the order prints from the API data, the number masked without bank_read', async ({ browser }) => {
    await withPeople(browser, PEOPLE, async (people) => {
      const { loan, member } = await creditAuthorised(people, { bank: 'verified' });
      const account = (await memberById(people.operator, member.id)).bank!.accountNumber;
      let paid: DisbursementJson | null = null;
      try {
        await stubPrint(people.treasurer);
        await people.treasurer.goto(`/asociacion/desembolsos/${loan.id}/orden`);
        await expect(people.treasurer.getByRole('heading', { name: 'Orden de desembolso', level: 1 })).toBeVisible();
        await expect(people.treasurer.getByTestId('order-notice')).toContainText('Modelo de prueba');
        await expect(people.treasurer.getByTestId('order-numbers')).toContainText(loan.orderNumber!);
        await expect(people.treasurer.getByTestId('order-numbers')).toContainText(loan.loanNumber!);
        await expect(people.treasurer.getByTestId('order-payee')).toContainText(account);
        await expect(people.treasurer.getByTestId('order-signatures')).toContainText('Presidencia');
        await expect(people.treasurer.getByTestId('order-signatures')).toContainText('Tesorería de la Junta');
        await expect(people.treasurer.getByTestId('order-hash')).toContainText(/[0-9a-f]{64}/);
        await people.treasurer.getByTestId('print').click();
        expect(await prints(people.treasurer)).toBe(1);

        // The accountant reads it with the number masked.
        await people.accountant.goto(`/asociacion/desembolsos/${loan.id}/orden`);
        await expect(people.accountant.getByTestId('order-payee')).toContainText('****');
        await expect(people.accountant.getByTestId('order-payee')).not.toContainText(account);

        // A reprint after the payment shows the disbursement that settled it.
        paid = await disburseByCheque(people.treasurer, loan, await bankAccountId(people.treasurer, BANK.industrial));
        await people.treasurer.reload();
        await expect(people.treasurer.getByTestId('order-disbursement')).toContainText(paid.number);
      } finally {
        if (paid) await voidDisbursement(people.accountant, paid);
      }
    });
  });
});

test.describe('UC-ASO-053 Record the disbursement', () => {
  test('TC-ASO-053-16 a cheque is recorded on screen: review, confirmation and receipt', async ({ browser }) => {
    await withPeople(browser, PEOPLE, async (people) => {
      const { loan, member } = await creditAuthorised(people, { bank: 'none' });
      const page = people.treasurer;
      let paid: DisbursementJson | null = null;
      try {
        await openTreasury(page, `?socio=${member.id}`);
        const row = orderRow(page, loan.orderNumber!);
        await row.getByTestId('record').click();
        const dialog = page.getByRole('dialog');
        await expect(dialog.getByTestId('record-order')).toContainText(loan.orderNumber!);
        // A member with no bank details is paid by cheque: the transfers are not offered and the reason is given.
        await expect(dialog.getByTestId('method-refused-ACH')).toContainText('no tiene datos bancarios');
        await expect(dialog.getByTestId('method-refused-ELECTRONICO')).toBeVisible();

        // The form refuses a cheque number that is not 1 to 20 digits before it is sent.
        await pick(page, dialog.getByTestId('record-account'), INDUSTRIAL);
        await pick(page, dialog.getByTestId('record-receivable'), RECEIVABLE_LABEL);
        await dialog.getByLabel('Referencia').fill('CHQ-1');
        await dialog.getByTestId('record-next').click();
        await expect(dialog.getByTestId('record-reference')).toContainText('El número del cheque lleva de 1 a 20 dígitos');
        const cheque = freshCheque();
        await dialog.getByLabel('Referencia').fill(cheque);
        await dialog.getByTestId('record-next').click();

        // The review shows the document, the amount and the payee, and the record waits for the confirmation.
        const review = dialog.getByTestId('record-review');
        await expect(review).toContainText(loan.orderNumber!);
        await expect(review).toContainText(moneyText(loan.amount, true));
        await expect(review).toContainText(cheque);
        await expect(review).toContainText(member.name);
        await expect(review).toContainText(RECEIVABLE_LABEL);
        await expect(dialog.getByTestId('record-save').getByRole('button')).toBeDisabled();
        await dialog.getByTestId('record-confirm').getByRole('checkbox').check();
        const answered = recorded(page);
        await dialog.getByTestId('record-save').click();
        paid = await answered;
        await expect(dialog.getByTestId('record-receipt')).toContainText(paid.number);
        await dialog.getByTestId('record-close').click();

        // The order leaves the list and the loan is current.
        await expect(dialog).toHaveCount(0);
        await expect(row).toHaveCount(0);
        expect((await loanById(page, loan.id)).status).toBe('VIGENTE');
      } finally {
        if (paid) await voidDisbursement(people.accountant, paid);
      }
    });
  });

  test('TC-ASO-053-17 a transfer needs verified details: only the cheque is offered, and the server refuses a transfer', async ({
    browser
  }) => {
    await withPeople(browser, PEOPLE, async (people) => {
      const { loan, member } = await creditAuthorised(people, { bank: 'unverified' });
      const page = people.treasurer;
      {
        await openTreasury(page, `?socio=${member.id}`);
        const row = orderRow(page, loan.orderNumber!);
        await expect(row.getByTestId('order-payee-state')).toHaveText('Sin verificar');
        await row.getByTestId('record').click();
        const dialog = page.getByRole('dialog');
        await expect(dialog.getByTestId('method-refused-ACH')).toContainText('otra persona debe verificar');
        await expect(dialog.getByTestId('method-refused-ELECTRONICO')).toContainText('otra persona debe verificar');
        await dialog.getByTestId('record-method').getByRole('combobox').click();
        await expect(page.getByRole('option')).toHaveText(['Cheque']);
        await page.keyboard.press('Escape');
        await dialog.getByRole('button', { name: 'Cancelar' }).click();

        // The server decides: a transfer to unverified details is refused whatever the screen offers.
        const answer = await page.request.post('/api/v1/association/disbursements', {
          headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
          data: {
            loanId: loan.id,
            method: 'ACH',
            bankAccountId: await bankAccountId(page, BANK.bac),
            reference: `E2E-ACH-${Date.now()}`,
            amount: loan.amount,
            disbursedOn: loan.disbursedOn,
            receivableAccountId: await receivableAccountId(page)
          }
        });
        expect(answer.status()).toBe(422);
        expect(((await answer.json()) as { code: string }).code).toBe('ASO_BANK_NOT_VERIFIED');
        // The loan stays `AUTORIZADO`: a spec leaves no posted entry behind.
        expect((await loanById(page, loan.id)).status).toBe('AUTORIZADO');
      }
    });
  });

  test("TC-ASO-053-18 a transfer is recorded to verified details, from another bank than the member's", async ({ browser }) => {
    await withPeople(browser, PEOPLE, async (people) => {
      const { loan, member } = await creditAuthorised(people, { bank: 'verified' });
      const account = (await memberById(people.operator, member.id)).bank!.accountNumber;
      const page = people.treasurer;
      let paid: DisbursementJson | null = null;
      try {
        await openTreasury(page, `?socio=${member.id}`);
        await orderRow(page, loan.orderNumber!).getByTestId('record').click();
        const dialog = page.getByRole('dialog');
        // The member banks at Banco Industrial: an ACH is paid from another bank's account (BR-PAY-042's check).
        await expect(dialog.getByTestId('method-refused-ACH')).toHaveCount(0);
        await pick(page, dialog.getByTestId('record-method'), 'Transferencia ACH');
        await pick(page, dialog.getByTestId('record-account'), BAC);
        await pick(page, dialog.getByTestId('record-receivable'), RECEIVABLE_LABEL);
        await dialog.getByLabel('Referencia').fill(`E2E-ACH-${Date.now()}`);
        await dialog.getByTestId('record-next').click();
        // The review names the payee's bank and the whole account number the treasurer will transfer to.
        await expect(dialog.getByTestId('record-review')).toContainText(account);
        await expect(dialog.getByTestId('record-review')).toContainText('Transferencia ACH');
        await dialog.getByTestId('record-confirm').getByRole('checkbox').check();
        const answered = recorded(page);
        await dialog.getByTestId('record-save').click();
        paid = await answered;
        await expect(dialog.getByTestId('record-receipt')).toContainText(paid.number);
        await dialog.getByTestId('record-close').click();
        expect((await loanById(page, loan.id)).status).toBe('VIGENTE');
      } finally {
        if (paid) await voidDisbursement(people.accountant, paid);
      }
    });
  });
});

test.describe('UC-ASO-054 Void the disbursement', () => {
  test("TC-ASO-054-12 the accountant voids a disbursed loan's order and it waits again in Treasury", async ({ browser }) => {
    await withPeople(browser, PEOPLE, async (people) => {
      const { loan, member } = await creditAuthorised(people, { bank: 'none' });
      const paid = await disburseByCheque(people.treasurer, loan, await bankAccountId(people.treasurer, BANK.industrial));
      try {
        // The recorder holds no void code: the order offers no void.
        await people.treasurer.goto(`/asociacion/desembolsos/${loan.id}/orden`);
        await expect(people.treasurer.getByTestId('order-disbursement')).toContainText(paid.number);
        await expect(people.treasurer.getByTestId('void-disbursement')).toHaveCount(0);

        // The accountant finds the loan among the disbursed ones and opens its order.
        const page = people.accountant;
        await page.goto(`/asociacion/desembolsos?vista=desembolsados&socio=${member.id}`);
        await page.getByTestId('disbursed').locator(`tr[data-folio="${loan.folio}"]`).getByTestId('disbursed-order').click();
        await expect(page.getByRole('heading', { name: 'Orden de desembolso', level: 1 })).toBeVisible();
        await page.getByTestId('void-disbursement').click();
        const dialog = page.getByRole('dialog');
        await expect(dialog.getByRole('button', { name: 'Anular' })).toBeDisabled();
        await dialog.getByLabel('Motivo de la anulación').fill('Desembolso registrado por error');
        await dialog.getByRole('button', { name: 'Anular' }).click();
        await expect(dialog).toHaveCount(0);

        // The order is back in Tesorería and the loan is authorised again.
        await expect(page.getByRole('heading', { name: 'Desembolso de préstamos', level: 1 })).toBeVisible();
        await page.goto(`/asociacion/desembolsos?socio=${member.id}`);
        await expect(orderRow(page, loan.orderNumber!)).toBeVisible();
        expect((await loanById(page, loan.id)).status).toBe('AUTORIZADO');
      } finally {
        // The void the screen made leaves the loan `AUTORIZADO`; if the screen failed first, the cheque is voided here as the accountant.
        if ((await loanById(people.treasurer, loan.id)).status === 'VIGENTE') await voidDisbursement(people.accountant, paid);
      }
    });
  });
});
