import { expect, test } from '@playwright/test';
import { CURRENT_YEAR, availabilityOf, ensureHintCell, freshReference, release, setBudgetable } from './support/budgets';
import { confirmDialog, pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// V270 T-BUD B3 stage 4 (UC-REP-041..043): "Reservas y compromisos". The accountant (contador@: `budget.read`, `budget_reservation.create`)
// reserves an amount of the expense account's cell and releases it. The year is the current one plus 4, which no other spec reads
// (the segments spec works +3), so the cell's figures are the spec's own; the reservation is released in `finally` anyway.

const YEAR = CURRENT_YEAR + 4;
const MONTH = 1;
const CELL_ACCOUNT = '612010109';
const REFERENCE = freshReference('E2E-RES');
const AMOUNT = '250.00';

const money = (cents: number): string =>
  `Q ${(cents / 100).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;

test.describe.configure({ mode: 'serial' });

test.beforeAll(async ({ browser }) => {
  await setBudgetable(browser, true);
  await ensureHintCell(browser, YEAR);
});
test.afterAll(async ({ browser }) => {
  // A reservation a failed run left pending is released through its own page.
  const accountant = await personPage(browser, USERS.contador);
  try {
    const answer = await accountant.request.get(`/api/v1/budget-reservations?year=${YEAR}&size=200`);
    const items = ((await answer.json()) as { items: { id: string; reference: string }[] }).items;
    for (const item of items.filter((row) => row.reference === REFERENCE)) await release(accountant, item.id);
  } finally {
    await accountant.context().close();
  }
  await setBudgetable(browser, false);
});

test('TC-REP-042-08 the accountant reserves on a cell on screen and its Comprometido rises', async ({ page }) => {
  await signIn(page, USERS.contador);
  const before = await availabilityOf(page, YEAR, MONTH);
  expect(before.accountBudgeted).toBe(true);

  await page.goto(`/reportes/reservas-y-compromisos?anio=${YEAR}`);
  await expect(page.getByRole('heading', { name: 'Reservas y compromisos', level: 1 })).toBeVisible();
  await expect(page.getByTestId('reserve-form')).toBeVisible();

  // The cell's available budget beside the form (UC-REP-040), once the account is chosen.
  await expect(page.getByTestId('availability-none')).toBeVisible();
  await pick(page, page.getByTestId('reserve-account'), 'Cuenta', CELL_ACCOUNT);
  await expect(page.getByTestId('availability-available')).toHaveText(money(before.available));
  await expect(page.getByTestId('availability-committed')).toHaveText(money(before.committed));

  await page.getByTestId('reserve-amount').getByRole('textbox').fill(AMOUNT);
  await expect(page.getByTestId('availability-after')).toContainText(money(before.available - 25_000).replace('Q ', ''));

  // "Reservar" waits for the reference.
  await expect(page.getByTestId('reserve').getByRole('button')).toBeDisabled();
  await page.getByTestId('reserve-reference').getByRole('textbox').fill(REFERENCE);
  await page.getByTestId('reserve').click();
  await expect(page.getByText(`Reserva ${REFERENCE} registrada.`)).toBeVisible();

  const row = page.locator(`[data-testid="budget-reservation"][data-reference="${REFERENCE}"]`);
  await expect(row).toHaveCount(1);
  await expect(row.getByTestId('reservation-status')).toHaveText('Pendiente');
  await expect(row.getByTestId('reservation-amount')).toContainText(AMOUNT);
  await expect(row.getByTestId('reservation-counted')).toContainText(AMOUNT);
  await expect(row.getByTestId('reservation-cell')).toContainText(CELL_ACCOUNT);
  await expect(row.getByTestId('release')).toBeVisible();

  // The cell's Comprometido rose by the amount, here and on the API.
  const after = await availabilityOf(page, YEAR, MONTH);
  expect(after.committed).toBe(before.committed + 25_000);
  expect(after.available).toBe(before.available - 25_000);
  await expect(page.getByTestId('availability-committed')).toHaveText(money(after.committed));

  // The same reference twice is refused with its own message (BR-REP-033).
  await page.getByTestId('reserve-amount').getByRole('textbox').fill(AMOUNT);
  await page.getByTestId('reserve-reference').getByRole('textbox').fill(REFERENCE);
  await page.getByTestId('reserve').click();
  await expect(page.getByTestId('form-error')).toContainText(REFERENCE);
});

test('TC-REP-043-04 the creator releases the reservation on screen and its Comprometido goes back', async ({ page }) => {
  await signIn(page, USERS.contador);
  const held = await availabilityOf(page, YEAR, MONTH);
  await page.goto(`/reportes/reservas-y-compromisos?anio=${YEAR}&estado=PENDIENTE`);
  const row = page.locator(`[data-testid="budget-reservation"][data-reference="${REFERENCE}"]`);
  await expect(row).toHaveCount(1);
  await row.getByTestId('release').click();
  await expect(page.getByRole('dialog')).toContainText(REFERENCE);
  await confirmDialog(page, 'Liberar');
  await expect(page.getByText(`Reserva ${REFERENCE} liberada.`)).toBeVisible();

  // It leaves "Pendiente"; under "Liberada" it counts for nothing and has no release.
  await expect(row).toHaveCount(0);
  await page.goto(`/reportes/reservas-y-compromisos?anio=${YEAR}&estado=LIBERADA`);
  const released = page.locator(`[data-testid="budget-reservation"][data-reference="${REFERENCE}"]`);
  await expect(released.getByTestId('reservation-status')).toHaveText('Liberada');
  await expect(released.getByTestId('reservation-counted')).toContainText('0.00');
  await expect(released.getByTestId('release')).toHaveCount(0);
  const after = await availabilityOf(page, YEAR, MONTH);
  expect(after.committed).toBe(held.committed - 25_000);
});

test('TC-REP-041-06 the list opens, and a reader without the create code has no form', async ({ page }) => {
  await signIn(page, USERS.contador);
  await page.goto('/reportes/reservas-y-compromisos');
  await expect(page.getByRole('heading', { name: 'Reservas y compromisos', level: 1 })).toBeVisible();
  // A user who does not create reservations has no form, and the list is read-only for them.
  const auditor = await personPage(page.context().browser()!, USERS.auditor);
  try {
    await auditor.goto(`/reportes/reservas-y-compromisos?anio=${YEAR}`);
    await expect(auditor.getByRole('heading', { name: 'Reservas y compromisos', level: 1 })).toBeVisible();
    await expect(auditor.getByTestId('reserve-form')).toHaveCount(0);
    await expect(auditor.getByTestId('release')).toHaveCount(0);
  } finally {
    await auditor.context().close();
  }
});
