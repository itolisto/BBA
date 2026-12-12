import { type APIRequestContext, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { recordMovement, voidAsFinance } from './support/bank-movements';
import { openMenuEntry } from './support/menu';
import { CREDIT_CUSTOMER, SALE_SERVICE, customerByName, issueSale, money, voidSales } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 14g: the treasury tray (UC-REP-025) and the cash flow, historical and projected, with its commitments, reserve and moved
// dates (UC-REP-027, UC-TRE-036..043). The demo's treasurer holds `cash_flow_plan.read` and `.update`. The spec plans one commitment
// through the screen and closes it (a commitment is never deleted: it is cancelled), and puts the reserve back in `finally`.

async function reserveOf(request: APIRequestContext): Promise<{ minimumReserve: number | null; etag: string }> {
  const answer = await request.get('/api/v1/cash-flow/settings');
  expect(answer.ok()).toBeTruthy();
  return { ...(await answer.json()), etag: answer.headers()['etag'] };
}

/** A date as the date inputs take it (`DD/MM/YYYY`). */
const typed = (iso: string): string => `${iso.slice(8, 10)}/${iso.slice(5, 7)}/${iso.slice(0, 4)}`;

const plusDays = (iso: string, days: number): string =>
  new Date(Date.parse(`${iso}T12:00:00Z`) + days * 86_400_000).toISOString().slice(0, 10);

interface ProjectionJson {
  periods: { index: number; from: string; to: string }[];
  rubros: { rubro: { id: string; code: string } | null; inflows: number[] }[];
}

/** The week and the rubro row of the projection whose inflows hold the sale [saleId], read through the API as the page's user. */
async function cellOf(page: Page, saleId: string, due: string): Promise<{ period: number; code: string }> {
  const projection = (await (
    await page.request.get('/api/v1/reports/cash-flow-projection', { params: { grain: 'WEEK' } })
  ).json()) as ProjectionJson;
  const period = projection.periods.find((p) => p.from <= due && due <= p.to)!.index;
  for (const row of projection.rubros.filter((r) => r.inflows[period] !== 0)) {
    const params: Record<string, string | number> = { grain: 'WEEK', period, direction: 'ENTRADA' };
    if (row.rubro) params['rubroId'] = row.rubro.id;
    const items = (await (await page.request.get('/api/v1/reports/cash-flow-projection/items', { params })).json()) as {
      items: { id: string }[];
    };
    if (items.items.some((item) => item.id === saleId)) return { period, code: row.rubro?.code ?? 'NONE' };
  }
  throw new Error(`the sale ${saleId} is in no inflow of week ${period}`);
}

async function setReserve(page: Page, minimumReserve: number | null): Promise<void> {
  const { etag } = await reserveOf(page.request);
  const answer = await page.request.put('/api/v1/cash-flow/settings', {
    data: { minimumReserve },
    headers: await headers(page, { 'If-Match': etag })
  });
  expect(answer.ok()).toBeTruthy();
}

test.describe('UC-REP-025 The treasury tray', () => {
  test('TC-REP-025-04 the tray on screen', async ({ page, browser }) => {
    await signIn(page, USERS.treasury);
    // A deposit of the bank of today, the row the spec looks for; voided by the finance manager in `finally` (BR-TRE-006).
    const reference = `BAND-${Date.now()}`;
    try {
      const movement = await recordMovement(page, reference, { amount: 123_400 });
      await openMenuEntry(page, 'treasury-tray');
      await expect(page).toHaveURL(/\/tesoreria\/bandeja/);
      await expect(page.getByRole('heading', { name: 'Bandeja de Tesorería', level: 1 })).toBeVisible();
      const row = page.getByTestId('tray').locator(`tbody tr[data-id="${movement.id}"]`);
      await expect(row).toHaveAttribute('data-kind', 'BANK_MOVEMENT');
      await expect(row.getByTestId('tray-amount')).toContainText('1,234.00');
      await expect(row.getByTestId('tray-link')).toHaveAttribute('href', `/tesoreria/movimientos/${movement.id}`);
      // The year from its first day: the filter goes to the URL.
      await page.getByLabel('Desde').fill('01/01/2026');
      await expect(page).toHaveURL(/desde=2026-01-01/);
      await expect(row).toBeVisible();
    } finally {
      await voidAsFinance(browser, reference);
    }
  });
});

test.describe('UC-REP-027 The cash flow, historical and projected', () => {
  test('TC-REP-027-08 the page, a commitment, the reserve and the light', async ({ page }) => {
    await signIn(page, USERS.treasury);
    const before = await reserveOf(page.request);
    const description = `Compromiso e2e ${Date.now()}`;
    try {
      await openMenuEntry(page, 'cash-flow');
      await expect(page).toHaveURL(/\/tesoreria\/flujo-de-caja/);
      await expect(page.getByRole('heading', { name: 'Flujo de caja histórico y proyectado', level: 1 })).toBeVisible();
      await expect(page.getByTestId('opening-cash')).toBeVisible();
      await expect(page.getByTestId('projection').locator('thead th')).toHaveCount(14);

      // Months, then back to weeks.
      await page.getByTestId('grain').getByRole('button', { name: '12 meses' }).click();
      await expect(page).toHaveURL(/vista=meses/);
      await expect(page.getByTestId('projection').locator('thead th')).toHaveCount(13);
      await page.getByTestId('grain').getByRole('button', { name: '13 semanas' }).click();

      // A planned outflow in the "Otros compromisos" rubro, seen in its row.
      await page.getByTestId('new-commitment').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByTestId('commitment-direction').click();
      await page.getByRole('option', { name: 'Salida' }).click();
      await dialog.getByTestId('commitment-rubro').click();
      await page.getByRole('option', { name: /^OTROS · / }).click();
      await dialog.getByLabel('Descripción').fill(description);
      await dialog.getByLabel('Monto').fill('1234.56');
      const date = new Date(Date.now() + 14 * 86_400_000);
      const typed = `${String(date.getDate()).padStart(2, '0')}/${String(date.getMonth() + 1).padStart(2, '0')}/${date.getFullYear()}`;
      await dialog.getByLabel('Fecha esperada').fill(typed);
      await dialog.getByTestId('save-commitment').click();
      await expect(dialog).toBeHidden();
      const row = page.getByTestId('commitment').filter({ hasText: description });
      await expect(row).toContainText('1,234.56');
      await expect(page.getByTestId('projection').locator('tr[data-rubro="OTROS"][data-side="outflows"]')).toContainText('1,234.56');

      // TC-TRE-037-04: its amount changed, which asks the change's reason (BR-TRE-021).
      await row.getByTestId('edit-commitment').click();
      const edit = page.getByRole('dialog');
      await edit.getByLabel('Monto').fill('2000');
      await edit.getByTestId('save-commitment').click();
      await expect(edit).toBeVisible();
      await edit.getByLabel('Motivo del cambio').fill('Cotización actualizada');
      await edit.getByTestId('save-commitment').click();
      await expect(edit).toBeHidden();
      await expect(row).toContainText('2,000.00');
      const listed = await page.request.get('/api/v1/cash-flow/commitments', { params: { status: 'PLANIFICADO', size: 200 } });
      const saved = ((await listed.json()).items as { description: string; amount: number }[]).find((c) => c.description === description)!;
      expect(saved.amount).toBe(200_000);

      // The reserve above the lowest closing turns the light amber.
      await page.getByTestId('edit-reserve').click();
      await page.getByRole('dialog').getByLabel('Reserva mínima').fill('999999999');
      await page.getByRole('dialog').getByTestId('save-reserve').click();
      await expect(page.getByTestId('minimum-reserve')).toContainText('999,999,999.00');
      await expect(page.getByTestId('light')).toContainText(/Amarillo|Rojo/);

      // Cancelled, it leaves the planned list and is kept as "Cancelado" (TC-TRE-037-04).
      await row.getByTestId('cancel-commitment').click();
      await page.getByRole('dialog').getByLabel('Motivo').fill('Prueba e2e');
      await page.getByRole('dialog').getByTestId('close-commitment').click();
      await expect(row).toHaveCount(0);
      const cancelled = await page.request.get('/api/v1/cash-flow/commitments', { params: { status: 'CANCELADO', size: 200 } });
      expect(((await cancelled.json()).items as { description: string }[]).some((c) => c.description === description)).toBeTruthy();
    } finally {
      await setReserve(page, before.minimumReserve ?? null);
      // A commitment left planned by a failure is cancelled, never deleted.
      const list = await page.request.get('/api/v1/cash-flow/commitments', { params: { status: 'PLANIFICADO', size: 200 } });
      for (const c of (await list.json()).items ?? []) {
        if (c.description === description) {
          await page.request.post(`/api/v1/cash-flow/commitments/${c.id}/close`, {
            data: { status: 'CANCELADO', reason: 'Limpieza e2e' },
            headers: await headers(page, { 'If-Match': `"${c.version}"` })
          });
        }
      }
    }
  });
});

test.describe("UC-REP-028 and UC-TRE-040 A figure's flows and a moved expected date", () => {
  test('TC-REP-028-03 and TC-TRE-040-04 a sale behind a figure, moved four weeks later', async ({ page, browser }) => {
    const seller = await personPage(browser, USERS.sales);
    const finance = await personPage(browser, USERS.finance);
    let saleId: string | null = null;
    let movedVersion: number | null = null;
    try {
      const customer = await customerByName(seller, CREDIT_CUSTOMER);
      const sale = await issueSale(seller, { customerId: customer.id, condition: 'CREDITO', lines: [{ code: SALE_SERVICE, units: 1 }] });
      saleId = sale.id;
      await signIn(page, USERS.treasury);
      const from = await cellOf(page, sale.id, sale.dueDate);

      // TC-REP-028-03: the figure of its week opens its flows, the sale among them.
      await openMenuEntry(page, 'cash-flow');
      const inflows = page.getByTestId('projection').locator(`tr[data-rubro="${from.code}"][data-side="inflows"]`);
      await inflows.locator('td').nth(from.period).getByTestId('projection-cell').click();
      const item = page.getByTestId('projection-items').getByTestId('projection-item').filter({ hasText: sale.number });
      await expect(item).toContainText(money(sale.total));

      // TC-TRE-040-04: "Mover fecha" four weeks later with its reason; the sale leaves its week for the other.
      const later = plusDays(sale.dueDate, 28);
      await item.getByTestId('move-date').click();
      const dialog = page.getByRole('dialog');
      await dialog.getByLabel('Fecha esperada').fill(typed(later));
      await dialog.getByLabel('Motivo').fill('El cliente pagará a fin de mes');
      const moved = page.waitForResponse(
        (r) => r.request().method() === 'PUT' && r.url().includes(`/cash-flow/expected-dates/SALE/${sale.id}`)
      );
      await dialog.getByTestId('save-date').click();
      const answer = await moved;
      expect(answer.status()).toBe(200);
      movedVersion = ((await answer.json()) as { version: number }).version;
      await expect(dialog).toBeHidden();
      const to = await cellOf(page, sale.id, later);
      expect(to.period).toBe(from.period + 4);
      await expect(inflows.locator('td').nth(to.period).getByTestId('projection-cell')).toBeVisible();
    } finally {
      try {
        // The moved date goes back first (UC-TRE-041, while the sale is open), then the finance manager voids the sale.
        if (saleId && movedVersion !== null) {
          const cleared = await page.request.delete(`/api/v1/cash-flow/expected-dates/SALE/${saleId}`, {
            headers: await headers(page, { 'If-Match': `"${movedVersion}"` })
          });
          expect(cleared.status()).toBe(204);
        }
      } finally {
        await voidSales(finance, [saleId]);
        await seller.context().close();
        await finance.context().close();
      }
    }
  });
});
