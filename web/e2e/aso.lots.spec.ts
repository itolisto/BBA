import { type Page, expect, test } from '@playwright/test';
import { moneyText } from './support/association';
import { loanById } from './support/loans';
import {
  COLLECTION_PEOPLE,
  type LotJson,
  asFile,
  cancelLot,
  isLastDayOfMonth,
  issueLot,
  liveLoan,
  lotById,
  lotFile,
  releaseLoan,
  requestedOf,
  returnWorkbook,
  sendLot
} from './support/lots';
import { openMenuEntry } from './support/menu';
import { withPeople } from './support/credit';

// "Descuentos para RR. HH." (UC-ASO-060..068, 075, 076; BR-ASO-024..027), on the real stack against the association (db/seeds/025, 200).
// A lot holds every live loan due in its month, so each spec first takes a loan of its own to `VIGENTE` with its first instalment this
// month (a single payment maturing at the month's end: `liveLoan(people, 'month')`) and works with the month it names. A spec that leaves a lot open cancels it in
// `finally` (the operator asks, the Gerencia approves: two people, BR-ASO-027) and puts its loan back to `AUTORIZADO`; the spec that applies a
// return cannot: an applied lot's payments stand (BR-ASO-023), so that loan stays `VIGENTE` with its lot's payment, like the demo's.

const rowOf = (page: Page, loanNumber: string) => page.getByTestId('lot-rows').locator(`tr[data-loan="${loanNumber}"]`);
const monthRow = (page: Page, loanNumber: string) => page.getByTestId('month-rows').locator(`tr[data-loan="${loanNumber}"]`);
const lotRow = (page: Page, number: string) => page.getByTestId('lots').locator(`tr[data-lot="${number}"]`);

async function openMonth(page: Page, month: string): Promise<void> {
  await page.goto(`/asociacion/descuentos?mes=${month}`);
  await expect(page.getByRole('heading', { name: 'Cuotas por planilla (asociación)', level: 1 })).toBeVisible();
  await expect(page.getByTestId('month-name')).toBeVisible();
}

const typedTotal = (cents: number): string => (cents / 100).toFixed(2);

/** The id of the lot the page opened, read from its address. */
async function openedLot(page: Page): Promise<string> {
  await expect(page).toHaveURL(/\/asociacion\/descuentos\/[0-9a-f-]{36}$/);
  return page.url().split('/').pop()!;
}

test.describe('UC-ASO-060 UC-ASO-061 UC-ASO-062 The month, the issue and the lots', () => {
  test.skip(isLastDayOfMonth(), 'a payment due in the month needs a maturity after today, inside the month');
  test('TC-ASO-060-20 the month home, TC-ASO-061-20 issue on screen and TC-ASO-062-20 the lots on screen', async ({ browser }) => {
    await withPeople(browser, COLLECTION_PEOPLE, async (people) => {
      const live = await liveLoan(people, 'month');
      const operator = people.operator;
      let lot: LotJson | null = null;
      try {
        // The entry is in the menu of who reads the lots; the month's home lists the loan with its expected amount.
        await operator.goto('/asociacion');
        await openMenuEntry(operator, 'asoc-lots');
        await openMonth(operator, live.month);
        const row = monthRow(operator, live.loan.loanNumber!);
        await expect(row.getByTestId('row-expected')).toHaveText(moneyText(live.loan.plan!.instalments[0].payment, true));
        await expect(operator.getByTestId('issue').getByRole('button')).toBeEnabled();

        // Issue: the lot is created with what the month showed and the page opens it.
        await operator.getByTestId('issue').click();
        await operator.getByRole('dialog').getByRole('button', { name: 'Emitir', exact: true }).click();
        const id = await openedLot(operator);
        lot = await lotById(operator, id);
        await expect(operator.getByTestId('lot-status')).toHaveText('Emitido');
        await expect(rowOf(operator, live.loan.loanNumber!)).toBeVisible();
        await expect(operator.getByTestId('download')).toBeVisible();
        await expect(operator.getByTestId('send')).toBeVisible();

        // The month now has an open lot: the home says so and the issue is disabled.
        await openMonth(operator, live.month);
        await expect(operator.getByTestId('open-lot')).toContainText(lot.number);
        await expect(operator.getByTestId('issue').getByRole('button')).toBeDisabled();

        // The list: the lot with its status; each filter narrows it.
        await expect(lotRow(operator, lot.number)).toHaveAttribute('data-status', 'EMITIDO');
        await operator.goto('/asociacion/descuentos?estado=APLICADO');
        // The list, its empty state or the filter's "no match" message (applied lots exist only after a spec that applies one): it has loaded.
        await expect(
          operator
            .getByTestId('lots')
            .or(operator.getByTestId('lots-empty'))
            .or(operator.getByText('Ningún resultado coincide con la búsqueda'))
        ).toBeVisible();
        await expect(lotRow(operator, lot.number)).toHaveCount(0);
        await operator.goto('/asociacion/descuentos?estado=EMITIDO');
        await expect(lotRow(operator, lot.number)).toBeVisible();
      } finally {
        if (lot) await cancelLot(people.operator, people.gerencia, lot);
        await releaseLoan(people, live);
      }
    });
  });
});

test.describe('UC-ASO-064 UC-ASO-065 UC-ASO-066 UC-ASO-075 Send, return and apply', () => {
  test.skip(isLastDayOfMonth(), 'a payment due in the month needs a maturity after today, inside the month');
  test('TC-ASO-064-20 send, TC-ASO-065-20 the return with errors then a clean one, TC-ASO-066-20 apply, TC-ASO-075-20 the lot', async ({
    browser
  }) => {
    await withPeople(browser, COLLECTION_PEOPLE, async (people) => {
      const live = await liveLoan(people, 'month');
      const operator = people.operator;
      const number = live.loan.loanNumber!;
      const lot = await issueLot(operator, live.month);
      let settled = false;
      try {
        const file = await lotFile(operator, lot);
        const asked = requestedOf(file);
        const requested = asked[number];
        const total = (changes: Record<string, number>) =>
          Object.entries(asked).reduce((sum, [loan, cents]) => sum + (changes[loan] ?? cents), 0);

        // Send: before it no return is accepted; after it the lot is "Enviado" with its reference.
        await operator.goto(`/asociacion/descuentos/${lot.id}`);
        await expect(operator.getByTestId('lot-status')).toHaveText('Emitido');
        await expect(operator.getByTestId('upload-return')).toHaveCount(0);
        await operator.getByTestId('send').click();
        await operator.getByRole('dialog').getByLabel('Referencia del envío').fill('ENV-E2E-1');
        await operator.getByTestId('save-send').click();
        await expect(operator.getByTestId('lot-status')).toHaveText('Enviado');
        await expect(operator.getByTestId('lot-summary')).toContainText('ENV-E2E-1');
        await expect(operator.getByTestId('upload-return')).toBeVisible();

        // A return that deducts more than asked: kept with its error by cell, and nothing to apply.
        const over = returnWorkbook(file, { [number]: { amount: requested + 100 } });
        await operator.getByTestId('upload-return').click();
        let dialog = operator.getByRole('dialog');
        await dialog.getByTestId('return-file').locator('input[type=file]').setInputFiles(asFile(over));
        await dialog.getByLabel('Referencia de la póliza').fill(`POL-E2E-${Date.now()}`);
        await dialog
          .getByTestId('return-total')
          .locator('input')
          .fill(typedTotal(total({ [number]: requested + 100 })));
        await dialog.getByTestId('save-return').click();
        await expect(dialog).toHaveCount(0);
        const bad = operator.getByTestId('returns').locator('article[data-clean="false"]');
        await expect(bad).toHaveCount(1);
        await expect(bad.getByTestId('return-errors').locator('tr[data-code="OVER_REQUESTED"]')).toContainText(
          'Se descontó más de lo solicitado'
        );
        await expect(bad.getByTestId('return-errors').locator('tr[data-code="OVER_REQUESTED"] th')).toHaveText(/^I\d+$/);
        await expect(operator.getByTestId('apply')).toHaveCount(0);

        // A clean return that deducts less, with its reason: "Aplicar" is offered for it alone.
        const less = requested - 1000;
        const clean = returnWorkbook(file, { [number]: { amount: less, reason: 'Descuento parcial de prueba' } });
        await operator.getByTestId('upload-return').click();
        dialog = operator.getByRole('dialog');
        await dialog.getByTestId('return-file').locator('input[type=file]').setInputFiles(asFile(clean));
        await dialog.getByLabel('Referencia de la póliza').fill(`POL-E2E-${Date.now()}-B`);
        await dialog
          .getByTestId('return-total')
          .locator('input')
          .fill(typedTotal(total({ [number]: less })));
        await dialog.getByTestId('save-return').click();
        await expect(dialog).toHaveCount(0);
        await expect(operator.getByTestId('returns').locator('article[data-clean="true"]')).toHaveCount(1);
        await expect(operator.getByTestId('apply')).toBeVisible();

        // Apply: a total that is not the entry's is refused and shown; the right one applies the lot.
        await operator.getByTestId('apply').click();
        dialog = operator.getByRole('dialog');
        await dialog
          .getByTestId('apply-total')
          .locator('input')
          .fill(typedTotal(total({ [number]: less }) + 100));
        await dialog.getByTestId('save-apply').click();
        await expect(dialog.getByTestId('apply-error')).toContainText('El total de los descuentos no coincide');
        await dialog
          .getByTestId('apply-total')
          .locator('input')
          .fill(typedTotal(total({ [number]: less })));
        await dialog.getByTestId('save-apply').click();
        await expect(dialog).toHaveCount(0);
        settled = true;
        await expect(operator.getByTestId('lot-status')).toHaveText('Aplicado');
        const payment = operator.getByTestId('lot-payments').locator(`tr:has-text("${number}")`);
        await expect(payment).toContainText(moneyText(less, true));
        await expect(operator.getByTestId('apply')).toHaveCount(0);

        // The payment is on the loan too, as a lot's, and the loan's standing moved.
        await operator.goto(`/asociacion/solicitudes/${live.loan.id}`);
        await expect(operator.getByTestId('payments').locator('tr[data-kind="LOTE"]')).toHaveCount(1);
        expect((await loanById(operator, live.loan.id)).standing!.paymentsApplied).toBe(1);
      } finally {
        // An applied lot stands; any other is cancelled and the loan put back.
        if (!settled) {
          await cancelLot(people.operator, people.gerencia, await lotById(operator, lot.id));
          await releaseLoan(people, live);
        }
      }
    });
  });
});

test.describe('UC-ASO-067 UC-ASO-068 UC-ASO-076 The cancellation', () => {
  test.skip(isLastDayOfMonth(), 'a payment due in the month needs a maturity after today, inside the month');
  test('TC-ASO-067-20 request, TC-ASO-076-20 reject and TC-ASO-068-20 approve on screen', async ({ browser }) => {
    await withPeople(browser, COLLECTION_PEOPLE, async (people) => {
      const live = await liveLoan(people, 'month');
      const lot = await sendLot(people.operator, await issueLot(people.operator, live.month));
      const operator = people.operator;
      const manager = people.gerencia;
      try {
        // The operator asks for the cancellation with a reason: the lot is marked and its actions are gone.
        await operator.goto(`/asociacion/descuentos/${lot.id}`);
        await operator.getByTestId('request-cancel').click();
        const dialog = operator.getByRole('dialog');
        await dialog.getByLabel('Motivo de la anulación (mínimo 5 caracteres)').fill('Mes equivocado');
        await dialog.getByRole('button', { name: 'Pedir anulación' }).click();
        await expect(dialog).toHaveCount(0);
        await expect(operator.getByTestId('cancel-banner')).toContainText('Mes equivocado');
        for (const gone of ['send', 'upload-return', 'apply', 'request-cancel', 'approve-cancel'])
          await expect(operator.getByTestId(gone)).toHaveCount(0);

        // The approver finds it in "Por atender", marked in the list, and rejects it with a reason: the lot is back to its state.
        await manager.goto('/por-atender');
        const line = manager.getByTestId('pending').locator('li[data-kind="ASOC_LOT_CANCEL_APPROVAL"]');
        await expect(line.getByTestId('pending-link')).toHaveText('Anulaciones de lote por aprobar');
        await line.getByTestId('pending-link').click();
        await expect(manager).toHaveURL(/\/asociacion\/descuentos\?cancelacion=si/);
        await expect(lotRow(manager, lot.number).getByTestId('lot-cancel-pending')).toBeVisible();
        await lotRow(manager, lot.number).getByTestId('lot-link').click();
        await manager.getByTestId('reject-cancel').click();
        const rejecting = manager.getByRole('dialog');
        await rejecting.getByLabel('Motivo del rechazo').fill('El mes es el correcto');
        await rejecting.getByRole('button', { name: 'Rechazar anulación' }).click();
        await expect(rejecting).toHaveCount(0);
        await expect(manager.getByTestId('cancel-banner')).toHaveCount(0);
        await expect(manager.getByTestId('lot-status')).toHaveText('Enviado');
        await expect(operator.getByTestId('request-cancel')).toHaveCount(0);
        await operator.reload();
        await expect(operator.getByTestId('request-cancel')).toBeVisible();

        // Asked again, the approver approves: the lot is cancelled and the month is free for another.
        await operator.getByTestId('request-cancel').click();
        await operator.getByRole('dialog').getByLabel('Motivo de la anulación (mínimo 5 caracteres)').fill('Se vuelve a emitir');
        await operator.getByRole('dialog').getByRole('button', { name: 'Pedir anulación' }).click();
        await expect(operator.getByTestId('cancel-banner')).toBeVisible();
        await manager.reload();
        await manager.getByTestId('approve-cancel').click();
        await manager.getByRole('dialog').getByRole('button', { name: 'Aprobar anulación' }).click();
        await expect(manager.getByTestId('lot-status')).toHaveText('Anulado');
        expect((await lotById(manager, lot.id)).status).toBe('ANULADO');
        await manager.goto(`/asociacion/descuentos?mes=${live.month}`);
        await expect(manager.getByTestId('open-lot')).toHaveCount(0);
      } finally {
        const now = await lotById(operator, lot.id);
        if (now.status !== 'ANULADO') await cancelLot(operator, manager, now);
        await releaseLoan(people, live);
      }
    });
  });
});
