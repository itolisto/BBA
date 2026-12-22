import { type Browser, type Page, expect, test } from '@playwright/test';
import { closeBalanced, closeOpenSessions, openSession } from './support/cash';
import { CLOSE_YEAR, ensureYear, periodsOf, postEntry, requestReopen, setPeriod, today } from './support/api';
import { USERS, signIn } from './support/session';
import { WEB_URL } from './support/stack';
import { menuIds } from './support/menu';
import { postableSaving } from './support/ledger';

// The seeded year, whose months TC-PER-001-01 reads.
const SEEDED = 2026;
// December of a past year the specs open themselves is the month they close and reopen (support/api.ts, CLOSE_YEAR).
const YEAR = CLOSE_YEAR;
const MONTH = 12;
const december = (page: Page) => page.locator(`tr[data-period="${MONTH}"]`);
const dialog = (page: Page) => page.locator('mat-dialog-container');

async function openPeriods(page: Page, year = YEAR): Promise<void> {
  await signIn(page, USERS.admin);
  if (year === YEAR) await ensureYear(page, YEAR);
  await page.goto(`/contabilidad/periodos?anio=${year}`);
}

/** Another person's session in a browser context of its own, so the spec's own session is left alone. */
async function personIn(browser: Browser, email: string): Promise<Page> {
  const context = await browser.newContext({ baseURL: WEB_URL, locale: 'es-GT' });
  const other = await context.newPage();
  await signIn(other, email);
  return other;
}

/** December closed with a reopening the administrator requested, as the API answers it (UC-PER-004). */
async function decemberRequested(page: Page): Promise<{ id: string; version: number }> {
  await ensureYear(page, YEAR);
  await setPeriod(page, YEAR, MONTH, 'CLOSED');
  const period = (await periodsOf(page, YEAR)).find((item) => item.month === MONTH)!;
  return period.pendingReopen ?? (await requestReopen(page, period, 'Ajuste autorizado por gerencia'));
}

/**
 * An open cash session of the cashier (who reads no period), so the current month's check `POS_SESSIONS_OPEN` fails; closed
 * balanced in `finally` (UC-POS-005 A1: nothing posted).
 */
async function withOpenSession(browser: Browser, body: () => Promise<void>): Promise<void> {
  const cashier = await personIn(browser, USERS.cashier);
  await closeOpenSessions(cashier);
  const session = await openSession(cashier);
  try {
    await body();
  } finally {
    await closeBalanced(cashier, session.id);
    await cashier.context().close();
  }
}

const currentMonth = (): { year: number; month: number } => {
  const [year, month] = today().split('-').map(Number);
  return { year, month };
};

test.describe('UC-PER-001 List the periods of a fiscal year', () => {
  test('TC-PER-001-01 periods of an opened year', async ({ page }) => {
    await openPeriods(page, SEEDED);
    await expect(page.locator('tbody tr')).toHaveCount(12);
    await expect(page.locator('tbody tr').first()).toContainText('Enero');
    await expect(page.locator('tbody tr').last()).toContainText('Diciembre');
    // The month lengths, February included.
    await expect(page.locator('tr[data-period="2"]')).toContainText('01/02/2026');
    await expect(page.locator('tr[data-period="2"]')).toContainText('28/02/2026');
    await expect(page.locator('tr[data-period="4"]')).toContainText('30/04/2026');
  });

  test('TC-PER-001-11 entries on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    // Today's month (the close and reopen specs use a past year since slice 13a).
    const [year] = today().split('-').map(Number);
    const date = today();
    await postEntry(page, `e2e partidas ${Date.now()}`, date);
    const posted = Number(date.slice(5, 7));
    const expected = await periodsOf(page, year);
    expect(expected.find((period) => period.month === posted)?.entryCount).toBeGreaterThan(0);

    await page.goto(`/contabilidad/periodos?anio=${year}`);
    await expect(page.getByRole('columnheader', { name: 'Partidas' })).toBeVisible();
    for (const period of expected) {
      await expect(page.locator(`tr[data-period="${period.month}"]`).getByTestId('entry-count')).toHaveText(
        new Intl.NumberFormat('es-GT').format(period.entryCount)
      );
    }
  });

  test('TC-PER-001-08 a year not opened offers to open it, only to who may', async ({ page, browser }) => {
    await openPeriods(page, 2001);
    await expect(page.getByRole('status').filter({ hasText: 'El ejercicio 2001 no está abierto' })).toBeVisible();
    await expect(page.getByRole('button', { name: 'Abrir ejercicio 2001' })).toBeVisible();

    // CONTADOR reads the periods but cannot open a year (PERMISSIONS.md, confirmed 2026-11-18). A second browser, so the
    // admin's session is left alone.
    const context = await browser.newContext({ baseURL: WEB_URL, locale: 'es-GT' });
    const other = await context.newPage();
    await signIn(other, USERS.contador);
    // Its menu holds exactly what its profile reads: the chart, the journal, the new entry and the periods.
    expect(await menuIds(other)).toEqual(expect.arrayContaining(['chart-of-accounts', 'journal-register', 'new-entry', 'periods']));
    await other.goto('/contabilidad/periodos?anio=2001');
    await expect(other.getByRole('status').filter({ hasText: 'El ejercicio 2001 no está abierto' })).toBeVisible();
    await expect(other.getByRole('button', { name: 'Abrir ejercicio 2001' })).toHaveCount(0);
    await context.close();
  });
});

test.describe('UC-PER-002 Open a fiscal year', () => {
  test('TC-PER-002-01 open the next year', async ({ page }) => {
    await signIn(page, USERS.admin);
    // A year stays opened for good, so the spec takes the first year in range that is not: on a later run there may be none.
    const candidates = [SEEDED + 1];
    let target: number | undefined;
    for (const year of candidates) if ((await periodsOf(page, year)).length === 0) target = year;
    test.skip(target === undefined, 'every year in range is already opened on this stack (an opened year cannot be undone)');

    await page.goto(`/contabilidad/periodos?anio=${target}`);
    await page.getByRole('button', { name: `Abrir ejercicio ${target}` }).click();
    await expect(page.locator('tbody tr')).toHaveCount(12);
    // Since slice 13a the months the calendar has not reached are "Por abrir" (BR-PER-006): the whole next year.
    await expect(page.locator('tbody tr').filter({ hasText: 'Por abrir' })).toHaveCount(12);
  });
});

test.describe('UC-PER-001 The states of slice 13a', () => {
  test('TC-PER-001-13 the states on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    // A month of the next year is FUTURE once that year is opened (TC-PER-002-01 opens it; opened here if it has not run).
    const next = Number(today().slice(0, 4)) + 1;
    await ensureYear(page, next);
    await page.goto(`/contabilidad/periodos?anio=${next}`);
    const january = page.locator('tr[data-period="1"]');
    await expect(january.getByTestId('period-state')).toContainText('Por abrir');
    await expect(january.getByRole('button')).toHaveCount(0);

    // December of the close year closed, then reopened by request and another person's approval: open until the 7th day.
    await ensureYear(page, YEAR);
    await setPeriod(page, YEAR, MONTH, 'CLOSED');
    await setPeriod(page, YEAR, MONTH, 'OPEN');
    await page.goto(`/contabilidad/periodos?anio=${YEAR}`);
    await expect(december(page).getByTestId('period-state')).toContainText('Abierto');
    // The element's text keeps the template's spaces around it: the pattern allows them.
    await expect(december(page).getByTestId('reopen-until')).toHaveText(/^\s*Reabierto hasta el \d{2}\/\d{2}\/\d{4}\s*$/);
  });

  test("TC-PER-001-14 the forced close's marks on screen", async ({ page }) => {
    // The nightly pass that closes a month by force is off on the e2e stack (UC-PER-003 A4) and nothing runs it over HTTP, so
    // the API's real answer is patched on December alone: closed by the system with what was pending (UC-PER-003 A3). November
    // keeps the API's own answer, with neither mark. December is put back as it was.
    await signIn(page, USERS.admin);
    await ensureYear(page, YEAR);
    const original = (await periodsOf(page, YEAR)).find((item) => item.month === MONTH)!.status as 'OPEN' | 'CLOSED';
    try {
      await setPeriod(page, YEAR, MONTH, 'CLOSED');
      await page.route(`**/api/v1/periods?year=${YEAR}*`, async (route) => {
        const response = await route.fetch();
        const body = (await response.json()) as { items: { month: number; forced: boolean; closedWithPending: boolean }[] };
        for (const item of body.items) if (item.month === MONTH) Object.assign(item, { forced: true, closedWithPending: true });
        await route.fulfill({ response, json: body });
      });
      await page.goto(`/contabilidad/periodos?anio=${YEAR}`);
      const state = december(page).getByTestId('period-state');
      await expect(state).toContainText('Cerrado');
      await expect(state.getByTestId('forced')).toHaveText(/^\s*Cerrado por el sistema\s*$/);
      await expect(state.getByTestId('with-pending')).toContainText('Con pendientes');
      const november = page.locator(`tr[data-period="${MONTH - 1}"]`).getByTestId('period-state');
      await expect(november).toBeVisible();
      await expect(november.getByTestId('forced')).toHaveCount(0);
      await expect(november.getByTestId('with-pending')).toHaveCount(0);
    } finally {
      await page.unrouteAll();
      await setPeriod(page, YEAR, MONTH, original);
    }
  });
});

test.describe('UC-PER-003 Close a period', () => {
  test('TC-PER-003-01 close from the screen', async ({ page }) => {
    await openPeriods(page);
    await setPeriod(page, YEAR, MONTH, 'OPEN');
    await page.reload();
    try {
      // Cancelling the question changes nothing.
      await december(page).getByRole('button', { name: 'Cerrar período' }).click();
      await expect(dialog(page).getByRole('heading', { name: `¿Cerrar el período diciembre ${YEAR}?` })).toBeVisible();
      await dialog(page).getByRole('button', { name: 'Cancelar' }).click();
      await expect(december(page)).toContainText('Abierto');

      await december(page).getByRole('button', { name: 'Cerrar período' }).click();
      // Since slice 13a the dialog lists the month's checks first (UC-PER-006).
      await expect(dialog(page).getByTestId('period-checks')).toBeVisible();
      await dialog(page).getByRole('button', { name: 'Cerrar período' }).click();
      await expect(december(page)).toContainText('Cerrado');
      await expect(december(page).getByRole('button', { name: 'Solicitar reapertura' })).toBeVisible();
    } finally {
      await setPeriod(page, YEAR, MONTH, 'OPEN');
    }
  });

  test('TC-PER-003-17 a pending blocking check disables Cerrar and says why', async ({ page, browser }) => {
    const { year, month } = currentMonth();
    await withOpenSession(browser, async () => {
      await openPeriods(page, year);
      const row = page.locator(`tr[data-period="${month}"]`);
      // The page knows a blocking check fails (BR-PER-008): "Cerrar" is disabled, and a reason line sits beside it (UX-1, LED-08).
      await expect(row.getByRole('button', { name: 'Cerrar período' })).toBeDisabled();
      await expect(row.getByTestId('checks-failing')).toContainText('resuélvalas para poder cerrar el mes');
      // The month's checks are one click away, the blocking one first and tagged.
      await row.getByRole('button', { name: 'Ver las verificaciones del período' }).click();
      const line = dialog(page).locator('tr[data-check="POS_SESSIONS_OPEN"]');
      await expect(line).toContainText('Sesiones de caja abiertas');
      await expect(line).toContainText('Pendiente');
      await expect(line).toContainText('Impide el cierre');
      await expect(dialog(page).locator('tbody tr').first()).toHaveAttribute('data-check', /.+/);
      await dialog(page).getByRole('button', { name: 'Listo' }).click();
      await expect(row.getByTestId('period-state')).toContainText('Abierto');
    });
  });
});

test.describe('UC-PER-006 The close checks of a period', () => {
  test('TC-PER-006-01 checks on screen', async ({ page, browser }) => {
    const { year, month } = currentMonth();
    await withOpenSession(browser, async () => {
      await openPeriods(page, year);
      await page.locator(`tr[data-period="${month}"]`).getByRole('button', { name: 'Ver las verificaciones del período' }).click();
      const rows = dialog(page).getByTestId('period-checks').locator('tbody tr');
      // Every check the modules answer, each with its state in words: six since slice 13a, seven with the depreciation's
      // (19a stage 5, built at 13a's merge), eight with the deposits in transit (slice 14e, a warning: "Aviso"), ten with payroll's two (slice 20d, T-PRL P1: the periods without a closed
      // run, blocking, and the closed runs unpaid, a warning; the checks read `CERRADA` and `PAGADA`, an authorized run has no entry yet), and eleven in December: since slice 22 the year's closing entry
      // (`PER_YEAR_CLOSE_MISSING`, BR-PER-012, blocking from 31 December) is a check of December alone.
      await expect(rows).toHaveCount(month === 12 ? 11 : 10);
      for (const state of await rows.locator('td bba-status-tag').allTextContents()) {
        expect(['Correcto', 'Pendiente', 'Aviso']).toContain(state.trim());
      }
      // A failing line links to its list, for who reads it (the administrator reads the cash sessions).
      const line = dialog(page).locator('tr[data-check="POS_SESSIONS_OPEN"]');
      await expect(line).toContainText('Pendiente');
      await line.getByTestId('check-link').click();
      await expect(page).toHaveURL(/\/ventas\/caja\/sesiones\?estado=ABIERTA/);
    });
  });

  // T-ASOC S6 (BR-ASO-029): the association answers the month's close with its unposted movements, a blocking check of its own company
  // (ASTRA's list above has none). A savings record dated today and left unposted makes it fail in the current month.
  test('TC-ASO-081-32 the association close check on screen', async ({ browser }) => {
    const operator = await personIn(browser, USERS.asoOperations);
    const admin = await personIn(browser, USERS.asoAdmin);
    try {
      await postableSaving(operator);
      const { year, month } = currentMonth();
      await admin.goto(`/contabilidad/periodos?anio=${year}`);
      await admin.locator(`tr[data-period="${month}"]`).getByRole('button', { name: 'Ver las verificaciones del período' }).click();
      const line = dialog(admin).locator('tr[data-check="ASO_MOVEMENTS_UNPOSTED"]');
      await expect(line).toContainText('Movimientos de la asociación sin contabilizar');
      await expect(line).toContainText('Pendiente');
      await line.getByTestId('check-link').click();
      await expect(admin).toHaveURL(/\/asociacion\/integracion-contable/);
    } finally {
      await operator.context().close();
      await admin.context().close();
    }
  });
});

test.describe('UC-PER-004 Request the reopening of a period', () => {
  test('TC-PER-004-01 request from the screen', async ({ page }) => {
    await openPeriods(page);
    await setPeriod(page, YEAR, MONTH, 'CLOSED');
    await page.reload();
    try {
      await december(page).getByRole('button', { name: 'Solicitar reapertura' }).click();
      const confirm = dialog(page).getByRole('button', { name: 'Solicitar reapertura' });
      await expect(confirm).toBeDisabled();
      await dialog(page).getByLabel('Motivo').fill('Ajuste autorizado por gerencia');
      await expect(confirm).toBeEnabled();
      await confirm.click();
      // Nothing changes until another person approves (BR-PER-009).
      await expect(december(page).getByTestId('reopen-pending')).toContainText('Reapertura solicitada');
      await expect(december(page).getByTestId('period-state')).toContainText('Cerrado');
      await expect(december(page).getByRole('button', { name: 'Solicitar reapertura' })).toHaveCount(0);
    } finally {
      await setPeriod(page, YEAR, MONTH, 'OPEN');
    }
  });
});

test.describe('UC-PER-005 Approve a reopening', () => {
  test('TC-PER-005-01 approve from the screen', async ({ page, browser }) => {
    await openPeriods(page);
    await decemberRequested(page);
    const finance = await personIn(browser, USERS.finance);
    try {
      // The requester sees no decision buttons (BR-APR-002).
      await page.reload();
      await expect(december(page).getByRole('button', { name: 'Aprobar reapertura' })).toHaveCount(0);

      await finance.goto(`/contabilidad/periodos?anio=${YEAR}`);
      await december(finance).getByRole('button', { name: 'Aprobar reapertura' }).click();
      await dialog(finance).getByRole('button', { name: 'Aprobar reapertura' }).click();
      await expect(december(finance).getByTestId('period-state')).toContainText('Abierto');
      await expect(december(finance).getByTestId('reopen-until')).toContainText('Reabierto hasta el');
    } finally {
      await finance.context().close();
      await setPeriod(page, YEAR, MONTH, 'OPEN');
    }
  });
});

test.describe('UC-PER-009 Reject a reopening', () => {
  test('TC-PER-009-01 reject from the screen', async ({ page, browser }) => {
    await openPeriods(page);
    await decemberRequested(page);
    const finance = await personIn(browser, USERS.finance);
    try {
      await finance.goto(`/contabilidad/periodos?anio=${YEAR}`);
      await december(finance).getByRole('button', { name: 'Rechazar la reapertura' }).click();
      const confirm = dialog(finance).getByRole('button', { name: 'Rechazar' });
      await expect(confirm).toBeDisabled();
      await dialog(finance).getByLabel('Motivo').fill('No corresponde: el ajuste va en el mes en curso');
      await confirm.click();
      await expect(december(finance).getByTestId('period-state')).toContainText('Cerrado');
      await expect(december(finance).getByTestId('reopen-pending')).toHaveCount(0);
    } finally {
      await finance.context().close();
      await setPeriod(page, YEAR, MONTH, 'OPEN');
    }
  });
});
