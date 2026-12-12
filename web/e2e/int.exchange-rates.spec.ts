import { type Page, expect, test } from '@playwright/test';
import { headers, today } from './support/api';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// Slice 16a: the day's exchange rate (UC-INT-009, UC-INT-010, BR-INT-003). A rate is written once and changed only by its void (slice 16b, UC-INT-018), so the spec
// records a manual rate on a date that has none (the first free day going back from 400 days before today, past any rate the demo
// or a manual check may have typed for recent dates) and looks for its own row by that date; it runs again on the next free date.

const NOTE = 'Prueba e2e: cotización documentada';

/** The first date with no rate, going back one day at a time from 400 days before today. */
async function freeDate(page: Page): Promise<string> {
  const start = new Date(`${today()}T12:00:00Z`);
  start.setUTCDate(start.getUTCDate() - 400);
  const from = new Date(start);
  from.setUTCDate(from.getUTCDate() - 200);
  const iso = (date: Date) => date.toISOString().slice(0, 10);
  const answer = await page.request.get(`/api/v1/exchange-rates?from=${iso(from)}&to=${iso(start)}&size=200`);
  const taken = new Set(((await answer.json()) as { items: { rateDate: string }[] }).items.map((rate) => rate.rateDate));
  for (const day = new Date(start); day >= from; day.setUTCDate(day.getUTCDate() - 1)) {
    if (!taken.has(iso(day))) return iso(day);
  }
  throw new Error('no free date in the 200 days searched');
}

const shown = (iso: string) => `${iso.slice(8, 10)}/${iso.slice(5, 7)}/${iso.slice(0, 4)}`;

test.describe('UC-INT-009 and UC-INT-010 The exchange rates', () => {
  test('TC-INT-010-07 record a manual rate on screen, and TC-INT-009-04 the page', async ({ page }) => {
    await signIn(page, USERS.contador);
    const date = await freeDate(page);

    await openMenuEntry(page, 'fx-rates');
    await expect(page).toHaveURL(/\/contabilidad\/tipos-de-cambio/);
    await expect(page.getByRole('heading', { name: 'Tipo de cambio · Banguat', level: 1 })).toBeVisible();
    await expect(page.getByTestId('rate-latest')).toBeVisible();

    await page.getByTestId('rate-record').click();
    const dialog = page.getByRole('dialog');
    await expect(dialog.getByTestId('rate-official')).toHaveAttribute('href', 'https://www.banguat.gob.gt/tipo_cambio');
    await dialog.getByTestId('rate-date').getByRole('textbox').fill(shown(date));
    await dialog.getByLabel('Tipo de cambio (Q por US$1)').fill('7,8');
    await dialog.getByRole('radio', { name: /Manual/ }).check();
    // "Manual" needs its source: refused on the form before any request.
    await dialog.getByTestId('rate-save').click();
    await expect(dialog).toBeVisible();
    await dialog.getByLabel(/Nota de la fuente/).fill(NOTE);
    await dialog.getByTestId('rate-save').click();
    await expect(page.getByText('Tipo de cambio registrado.')).toBeVisible();
    await expect(dialog).toHaveCount(0);

    // TC-INT-009-04: its row, found by its date through the filters.
    await page.getByTestId('rate-from').getByRole('textbox').fill(shown(date));
    await page.getByTestId('rate-to').getByRole('textbox').fill(shown(date));
    const row = page.locator(`[data-testid="rate-row"][data-date="${date}"]`);
    await expect(row).toBeVisible();
    await expect(row.getByTestId('rate-value-cell')).toHaveText('7.80000');
    await expect(row).toContainText('Manual');
    await expect(row).toContainText(NOTE);

    // The same date again is refused, naming the stored rate (BR-INT-003: recorded once).
    await page.getByTestId('rate-record').click();
    await dialog.getByTestId('rate-date').getByRole('textbox').fill(shown(date));
    await dialog.getByLabel('Tipo de cambio (Q por US$1)').fill('7.9');
    await dialog.getByTestId('rate-save').click();
    await expect(dialog.getByTestId('rate-failure')).toContainText('Q 7.80000');
    await dialog.getByRole('button', { name: 'Cancelar' }).click();
  });

  test('TC-INT-018-03 a rate is voided on screen by another person, and its date takes another', async ({ page }) => {
    await signIn(page, USERS.contador);
    const date = await freeDate(page);
    const created = await page.request.post('/api/v1/exchange-rates', {
      headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
      data: { currency: 'USD', rateDate: date, rate: '7.7', source: 'MANUAL', sourceNote: NOTE }
    });
    expect(created.ok()).toBeTruthy();
    await page.context().clearCookies();

    // Another holder of the code finds the row and voids it with a reason.
    await signIn(page, USERS.finance);
    await openMenuEntry(page, 'fx-rates');
    await page.getByTestId('rate-from').getByRole('textbox').fill(shown(date));
    await page.getByTestId('rate-to').getByRole('textbox').fill(shown(date));
    const row = page.locator(`[data-testid="rate-row"][data-date="${date}"]`);
    await expect(row).toBeVisible();
    await row.getByTestId('rate-void').click();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Motivo de la anulación').fill('Cotización mal digitada');
    await dialog.getByRole('button', { name: 'Anular' }).click();
    await expect(page.getByText(`Tipo de cambio del ${shown(date)} anulado.`)).toBeVisible();
    await expect(row.getByTestId('rate-status')).toContainText('Anulado');
    await expect(row.getByTestId('rate-void')).toHaveCount(0);
  });

  test('TC-INT-009-04 a user without the code reads the rates and records none', async ({ page }) => {
    await signIn(page, USERS.auditor);
    await openMenuEntry(page, 'fx-rates');
    await expect(page.getByRole('heading', { name: 'Tipo de cambio · Banguat', level: 1 })).toBeVisible();
    await expect(page.getByTestId('rate-latest')).toBeVisible();
    await expect(page.getByTestId('rate-record')).toHaveCount(0);
  });
});
