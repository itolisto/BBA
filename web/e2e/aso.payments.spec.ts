import { type Locator, type Page, expect, test } from '@playwright/test';
import { moneyText } from './support/association';
import { withPeople } from './support/credit';
import { loanById } from './support/loans';
import { COLLECTION_PEOPLE, type LiveLoan, type PaymentJson, liveLoan, recordPayment, releaseLoan, voidPayment } from './support/lots';

// A loan's collections on its page and the exceptions' queue (UC-ASO-043 live reads, 069..073, 077, 078; BR-ASO-022, 023, 028), on the real
// stack against the association (db/seeds/025, 200). Each spec takes a loan of its own to `VIGENTE` (`liveLoan`) and puts it back to
// `AUTORIZADO` in `finally`: its payments voided first, as the accountant (the recorder never voids, BR-APR-007), then its disbursement.
// Operations records payments and requests exceptions, the Gerencia decides them, the accountant voids, `admin3` holds every code.

const loanPage = (id: string): string => `/asociacion/solicitudes/${id}`;
const payments = (page: Page): Locator => page.getByTestId('payments');
const exceptions = (page: Page): Locator => page.getByTestId('exceptions');

async function pick(page: Page, field: Locator, option: string): Promise<void> {
  await field.getByRole('combobox').click();
  await page.getByRole('option', { name: option, exact: true }).click();
}

/** The payment the page just recorded: the answer of its `POST`, with the version a void needs. */
const recorded = (page: Page): Promise<PaymentJson> =>
  page
    .waitForResponse((answer) => /\/loans\/[0-9a-f-]+\/payments$/.test(answer.url()) && answer.request().method() === 'POST')
    .then((answer) => answer.json() as Promise<PaymentJson>);

/** Puts the loan back: the voids newest first as the accountant, then the disbursement. */
async function putBack(people: Parameters<typeof releaseLoan>[0], live: LiveLoan, made: PaymentJson[]): Promise<void> {
  for (const payment of [...made].reverse()) await voidPayment(people.accountant, payment).catch(() => undefined);
  await releaseLoan(people, live);
}

test.describe('UC-ASO-043 UC-ASO-069 UC-ASO-078 Payments and the live plan', () => {
  test('TC-ASO-043-14 the collections section, TC-ASO-069-20 record a payment and TC-ASO-078-20 the live plan', async ({ browser }) => {
    await withPeople(browser, COLLECTION_PEOPLE, async (people) => {
      const live = await liveLoan(people);
      const page = people.operator;
      const made: PaymentJson[] = [];
      try {
        await page.goto(loanPage(live.loan.id));
        await expect(page.getByTestId('collections')).toBeVisible();
        await expect(page.getByTestId('standing')).toContainText(moneyText(live.loan.amount, true));
        await expect(page.getByTestId('live-plan-source')).toContainText('plan original');
        await expect(page.getByTestId('record-payment').getByRole('button')).toBeEnabled();
        await expect(payments(page)).toHaveCount(0);

        // An instalment: the form carries the planned amount; the result shows the split the server made and the standing after.
        await page.getByTestId('record-payment').click();
        let dialog = page.getByRole('dialog');
        await expect(dialog.getByTestId('payment-amount').locator('input')).toHaveValue(
          (live.loan.plan!.instalments[0].payment / 100).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
        );
        await dialog.getByLabel('Referencia', { exact: true }).fill(`REC-E2E-${Date.now()}`);
        let answer = recorded(page);
        await dialog.getByTestId('save-payment').click();
        made.push(await answer);
        await expect(dialog.getByTestId('payment-result')).toContainText(made[0].number);
        await expect(dialog.getByTestId('payment-result')).toContainText(moneyText(made[0].interest, true));
        await dialog.getByTestId('payment-close').click();
        await expect(payments(page).locator('tr[data-kind="CUOTA"]')).toHaveCount(1);
        expect((await loanById(page, live.loan.id)).standing!.instalmentsTaken).toBe(1);

        // An extra payment to capital: it shortens the plan, which is now the revised one with the first instalment taken.
        await page.getByTestId('record-payment').click();
        dialog = page.getByRole('dialog');
        await pick(page, dialog.getByTestId('payment-kind'), 'Abono a capital');
        await dialog.getByTestId('payment-amount').locator('input').fill('500.00');
        await dialog.getByLabel('Referencia', { exact: true }).fill(`REC-E2E-${Date.now()}-B`);
        answer = recorded(page);
        await dialog.getByTestId('save-payment').click();
        made.push(await answer);
        await expect(dialog.getByTestId('payment-result')).toContainText(moneyText(50_000, true));
        await dialog.getByTestId('payment-close').click();
        await expect(payments(page).locator('tr[data-kind="ABONO_CAPITAL"]')).toHaveCount(1);
        await expect(page.getByTestId('live-plan-source')).toContainText('plan revisado');
        await expect(page.getByTestId('live-plan').locator('tr[data-number="1"]')).toHaveAttribute('data-state', 'TAKEN');
        expect((await loanById(page, live.loan.id)).plan!.instalments.length).toBeGreaterThan(0);

        // A reader without the payment code sees the table and the standing, and no form.
        await people.gerencia.goto(loanPage(live.loan.id));
        await expect(payments(people.gerencia)).toBeVisible();
        await expect(people.gerencia.getByTestId('record-payment')).toHaveCount(0);
      } finally {
        await putBack(people, live, made);
      }
    });
  });

  test('TC-ASO-069-21 an instalment below the planned amount asks its reason; a payment over the arrears is refused', async ({
    browser
  }) => {
    await withPeople(browser, COLLECTION_PEOPLE, async (people) => {
      const live = await liveLoan(people);
      const page = people.operator;
      const made: PaymentJson[] = [];
      try {
        await page.goto(loanPage(live.loan.id));
        await page.getByTestId('record-payment').click();
        const dialog = page.getByRole('dialog');
        await expect(dialog.getByTestId('payment-reason')).toHaveCount(0);
        await dialog.getByTestId('payment-amount').locator('input').fill('100.00');
        await dialog.getByLabel('Referencia', { exact: true }).fill(`REC-E2E-${Date.now()}`);
        await expect(dialog.getByTestId('payment-reason')).toBeVisible();
        // Without the reason the server refuses it (BR-ASO-022) and the dialog says so.
        await dialog.getByTestId('save-payment').click();
        await expect(dialog.getByTestId('payment-error')).toBeVisible();
        await dialog.getByLabel('Motivo de pagar menos').fill('Pago parcial de prueba');
        const answer = recorded(page);
        await dialog.getByTestId('save-payment').click();
        made.push(await answer);
        await expect(dialog.getByTestId('payment-result')).toContainText(moneyText(10_000, true));
        await dialog.getByTestId('payment-close').click();
        await expect(payments(page).locator('tr[data-kind="CUOTA"]')).toHaveCount(1);

        // A recovery above the arrears is refused by the server.
        await page.getByTestId('record-payment').click();
        const recovery = page.getByRole('dialog');
        await pick(page, recovery.getByTestId('payment-kind'), 'Recuperación de atraso');
        await recovery.getByTestId('payment-amount').locator('input').fill('999999.00');
        await recovery.getByLabel('Referencia', { exact: true }).fill(`REC-E2E-${Date.now()}-R`);
        await recovery.getByTestId('save-payment').click();
        await expect(recovery.getByTestId('payment-error')).toContainText('El pago supera lo que permite este tipo');
        await recovery.getByRole('button', { name: 'Cancelar' }).click();
      } finally {
        await putBack(people, live, made);
      }
    });
  });
});

test.describe('UC-ASO-070 Void a payment', () => {
  // The void needs the payment's version for `If-Match`, which the loan's payment rows do not carry yet (a second person reads the loan,
  // not the answer of the payment's creation): until `AssociationLoanPaymentRow` has `version` the on-screen void answers 428.
  test('TC-ASO-070-20 the accountant voids the last payment; its recorder is shown why not', async ({ browser }) => {
    await withPeople(browser, COLLECTION_PEOPLE, async (people) => {
      const live = await liveLoan(people);
      const payment = await recordPayment(people.admin, live.loan, 'ABONO_CAPITAL', 50_000);
      let voided = false;
      try {
        // The recorder holds the void code (`admin3`) and is shown the action disabled with its reason.
        await people.admin.goto(loanPage(live.loan.id));
        await expect(people.admin.getByTestId('void-payment').getByRole('button')).toBeDisabled();
        await expect(people.admin.getByTestId('void-blocked')).toContainText('Quien registró el pago no lo anula');

        // Another person with the code voids it with a reason: the loan returns to its earlier standing.
        const page = people.accountant;
        await page.goto(loanPage(live.loan.id));
        await page.getByTestId('void-payment').click();
        const dialog = page.getByRole('dialog');
        await dialog.getByLabel('Motivo de la anulación').fill('Recibo duplicado');
        await dialog.getByRole('button', { name: 'Anular', exact: true }).click();
        await expect(dialog).toHaveCount(0);
        voided = true;
        await expect(payments(page).locator(`tr[data-payment="${payment.number}"]`)).toHaveAttribute('data-status', 'ANULADO');
        await expect(page.getByTestId('void-payment')).toHaveCount(0);
        expect((await loanById(page, live.loan.id)).standing!.paymentsApplied).toBe(0);
        // The operator, who may record, may not void.
        await people.operator.goto(loanPage(live.loan.id));
        await expect(people.operator.getByTestId('void-payment')).toHaveCount(0);
      } finally {
        if (!voided) await voidPayment(people.accountant, payment).catch(() => undefined);
        await releaseLoan(people, live);
      }
    });
  });
});

test.describe('UC-ASO-071 UC-ASO-072 UC-ASO-073 UC-ASO-077 The exceptions', () => {
  test('TC-ASO-071-20 request, TC-ASO-073-20 the queue, TC-ASO-072-20 decide and TC-ASO-077-20 revoke on screen', async ({ browser }) => {
    await withPeople(browser, COLLECTION_PEOPLE, async (people) => {
      const live = await liveLoan(people);
      const operator = people.operator;
      const manager = people.gerencia;
      const admin = people.admin;
      const number = live.loan.loanNumber!;
      const rowByNumber = (page: Page, exception: string) =>
        page.getByTestId('exceptions-queue').locator(`tr[data-exception="${exception}"]`);
      try {
        // Request: a lower amount, a listed reason and the member's written request; the exception is pending on the loan and the form is closed.
        await operator.goto(loanPage(live.loan.id));
        await operator.getByTestId('request-exception').click();
        let dialog = operator.getByRole('dialog');
        await expect(dialog.getByTestId('exception-next')).toContainText(moneyText(live.loan.plan!.instalments[0].payment));
        await dialog.getByTestId('exception-amount').locator('input').fill('100.00');
        await pick(operator, dialog.getByTestId('exception-reason'), 'Emergencia familiar');
        await dialog.getByLabel('Solicitud del asociado').fill(`SOL-E2E-${Date.now()}`);
        await dialog.getByTestId('save-exception').click();
        await expect(dialog).toHaveCount(0);
        const first = exceptions(operator).locator('tr[data-exception]').first();
        const exception = (await first.getAttribute('data-exception'))!;
        await expect(first).toHaveAttribute('data-status', 'PENDIENTE');
        await expect(operator.getByTestId('record-payment').getByRole('button')).toBeDisabled();
        await expect(operator.getByTestId('collections-blocked')).toContainText('excepción abierta');
        await expect(first.getByTestId('decide-exception')).toHaveCount(0);

        // The queue: the operator reads it, the Gerencia (the loan is under its limit) also decides.
        await operator.goto('/asociacion/excepciones?estado=PENDIENTE');
        await expect(rowByNumber(operator, exception).getByTestId('exception-route')).toBeVisible();
        await expect(rowByNumber(operator, exception).getByTestId('decide')).toHaveCount(0);
        await manager.goto('/asociacion/excepciones?estado=PENDIENTE');
        await rowByNumber(manager, exception).getByTestId('decide').click();
        dialog = manager.getByRole('dialog');
        await dialog.getByTestId('decide-reference').locator('input').fill('ACTA-E2E-1');
        await dialog.getByTestId('save-authorise').click();
        await expect(dialog).toHaveCount(0);
        await manager.goto('/asociacion/excepciones?estado=AUTORIZADA');
        await expect(rowByNumber(manager, exception).getByTestId('exception-status')).toHaveText('Autorizada');
        await manager.goto('/asociacion/excepciones?estado=PENDIENTE');
        await expect(rowByNumber(manager, exception)).toHaveCount(0);

        // Revoke, by another approver with a reason: the exception is `Revocada` and the loan's payment form opens again.
        await admin.goto('/asociacion/excepciones?estado=AUTORIZADA');
        await rowByNumber(admin, exception).getByTestId('revoke').click();
        dialog = admin.getByRole('dialog');
        await dialog.getByLabel('Motivo de la revocación').fill('Ya pagó la cuota');
        await dialog.getByRole('button', { name: 'Revocar', exact: true }).click();
        await expect(dialog).toHaveCount(0);
        await operator.goto(loanPage(live.loan.id));
        await expect(operator.getByTestId('record-payment').getByRole('button')).toBeEnabled();
        await expect(exceptions(operator).locator(`tr[data-exception="${exception}"]`)).toHaveAttribute('data-status', 'REVOCADA');

        // Who requested an exception does not decide it, the administrator included; the Gerencia rejects it.
        await admin.goto(loanPage(live.loan.id));
        await admin.getByTestId('request-exception').click();
        dialog = admin.getByRole('dialog');
        await dialog.getByTestId('exception-amount').locator('input').fill('0');
        await pick(admin, dialog.getByTestId('exception-reason'), 'Otra');
        await dialog.getByLabel('Solicitud del asociado').fill(`SOL-E2E-${Date.now()}-B`);
        await dialog.getByTestId('save-exception').click();
        await expect(dialog).toHaveCount(0);
        const second = (await exceptions(admin).locator('tr[data-status="PENDIENTE"]').first().getAttribute('data-exception'))!;
        await admin.goto('/asociacion/excepciones?estado=PENDIENTE');
        await rowByNumber(admin, second).getByTestId('decide').click();
        dialog = admin.getByRole('dialog');
        await dialog.getByTestId('decide-reference').locator('input').fill('ACTA-E2E-2');
        await dialog.getByTestId('save-authorise').click();
        await expect(dialog.getByTestId('decide-error')).toContainText('Quien solicitó la excepción de cuota no la decide');
        await dialog.getByRole('button', { name: 'Cancelar' }).click();
        await manager.goto('/asociacion/excepciones?estado=PENDIENTE');
        await rowByNumber(manager, second).getByTestId('decide').click();
        dialog = manager.getByRole('dialog');
        await dialog.getByTestId('decide-reference').locator('input').fill('ACTA-E2E-3');
        await dialog.getByTestId('save-reject').click();
        await expect(dialog).toHaveCount(0);
        await manager.goto('/asociacion/excepciones?estado=RECHAZADA');
        await expect(rowByNumber(manager, second)).toBeVisible();
        await expect(manager.getByTestId('exceptions-queue').locator(`a:has-text("${number}")`).first()).toBeVisible();
      } finally {
        await releaseLoan(people, live);
      }
    });
  });
});
