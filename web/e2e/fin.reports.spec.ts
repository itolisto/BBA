import { type Locator, type Page, expect, test } from '@playwright/test';
import { type EntryJson, accountByCode, headers, postEntry, today, voidEntry } from './support/api';
import { USERS, expireAccessToken, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

/**
 * Picks an option of a `bba-select` (a Material select) by its visible text, and waits until its panel is gone: opening the next
 * select while this one is still closing loses the new panel, which no person is fast enough to do.
 */
async function choose(page: Page, select: Locator, option: string): Promise<void> {
  await select.locator('mat-select').click();
  await page.getByRole('option', { name: option, exact: true }).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
}

/** The text of the last cell of a row: its amount. */
const lastCell = (row: Locator): Promise<string> => row.locator('td').last().innerText();

/** Loads every further page of a book: one click and one answer at a time, until the button is gone. */
async function loadAll(page: Page): Promise<void> {
  // The first page has to be on screen before asking whether there is a second one: until then there is no button to see.
  await expect(page.locator('bba-spinner')).toHaveCount(0);
  const more = page.getByTestId('load-more');
  // A page is 50 entries or 100 lines; the local stack holds what the specs posted.
  for (let pages = 0; pages < 60; pages++) {
    if (!(await more.isVisible())) return;
    const answered = page.waitForResponse((response) => response.url().includes('/api/v1/reports/') && response.url().includes('cursor='));
    await more.getByRole('button').click();
    await answered;
    // The rows of that answer are on screen once the button is either gone (the last page) or ready for the next click.
    await expect(async () => {
      expect(!(await more.isVisible()) || (await more.getByRole('button').isEnabled())).toBe(true);
    }).toPass();
  }
}

/** Picks the first branch of the dimension filter bar (the demo has branches) and waits until its panel is gone. */
async function chooseFirstBranch(page: Page): Promise<void> {
  await page.getByTestId('filter-branch').locator('mat-select').click();
  await page.getByRole('option').nth(1).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
}

/** Takes the branch filter away with "Todas". */
async function clearBranch(page: Page): Promise<void> {
  await page.getByTestId('filter-branch').locator('mat-select').click();
  await page.getByRole('option', { name: 'Todas', exact: true }).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
}

/** The 612 account the breakdown spec posts to ("Comisiones" of the V41 chart), and a posting of 125.00 against the cash account. */
const COMMISSIONS = '612010102';
async function postCommission(page: Page, concept: string): Promise<EntryJson> {
  const expense = await accountByCode(page, COMMISSIONS, 'EXPENSE');
  const cash = await accountByCode(page, '111010101', 'ASSET');
  const answer = await page.request.post('/api/v1/journal-entries', {
    data: {
      date: today(),
      concept,
      reference: null,
      lines: [
        { accountId: expense.id, description: null, debit: 12500, credit: 0 },
        { accountId: cash.id, description: null, debit: 0, credit: 12500 }
      ]
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok()) throw new Error(`posting the commission answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as EntryJson;
}

test.describe('UC-FIN Books and financial statements', () => {
  test('TC-FIN-001-01 trial balance on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await postEntry(page, `e2e balanza ${Date.now()}`);
    await openMenuEntry(page, 'trial-balance');
    await expect(page.getByRole('heading', { name: 'Balanza de comprobación' })).toBeVisible();

    const table = page.getByTestId('trial-balance');
    // Level 4 by default: the entry's two accounts roll up to their level-4 ancestors.
    await expect(table.locator('tr[data-code="11101"]')).toBeVisible();
    await expect(table.locator('tr[data-code="21101"]')).toBeVisible();
    await expect(page.getByTestId('unbalanced')).toHaveCount(0);
    // Debits equal credits in the totals.
    const totals = page.getByTestId('totals').locator('td.num');
    expect(await totals.nth(2).innerText()).toBe(await totals.nth(3).innerText());
    expect(await totals.nth(4).innerText()).toBe(await totals.nth(5).innerText());

    // The level changes the rows, and is kept in the URL.
    await choose(page, page.getByTestId('level'), 'Nivel 6');
    await expect(table.locator('tr[data-code="111010101"]')).toContainText('Caja Tienda');
    await expect(table.locator('tr[data-code="11101"]')).toHaveCount(0);
    await expect(page).toHaveURL(/nivel=6/);
    await choose(page, page.getByTestId('level'), 'Nivel 1');
    await expect(table.locator('tr[data-code="1"]')).toContainText('ACTIVO');
    await expect(table.locator('tr[data-code="2"]')).toContainText('PASIVO');
    await expect(table.locator('tr[data-code="111010101"]')).toHaveCount(0);

    // Any dates of one year (slice 18a): "Este mes" puts this month up to today in the URL, and the entry of today is there.
    const year = today().slice(0, 4);
    await choose(page, page.getByTestId('quick'), 'Este mes');
    await expect(page).toHaveURL(new RegExp(`desde=${today().slice(0, 8)}01&hasta=${today()}`));
    await expect(table.locator('tr[data-code="1"]')).toContainText('ACTIVO');

    // A link in the month form of before slice 18a reads as the days of its months.
    await page.goto(`/reportes/balanza?anio=${year}&de=3&a=3`);
    await expect(page.getByTestId('quick')).toContainText(`Marzo ${year}`);
    await expect(page.getByRole('textbox', { name: 'Desde', exact: true })).toHaveValue(`01/03/${year}`);
    await expect(page.getByRole('textbox', { name: 'Hasta', exact: true })).toHaveValue(`31/03/${year}`);

    // A year with nothing posted reads as empty, not as an error.
    const empty = Number(year) - 8;
    await page.goto(`/reportes/balanza?desde=${empty}-01-01&hasta=${empty}-12-31`);
    await expect(page.getByText('Sin movimientos')).toBeVisible();
    // A range over two years is said on the screen, without asking.
    await page.goto(`/reportes/balanza?desde=${Number(year) - 1}-12-01&hasta=${year}-01-31`);
    await expect(page.getByTestId('range-problem')).toContainText('mismo año');

    // The warning of books that do not balance. The database never lets them get there (the stored balances come from balanced
    // entries), so the answer is changed on its way to the browser: the only way to see the screen's one alarm.
    await page.route('**/api/v1/reports/trial-balance*', async (route) => {
      const answer = await route.fetch();
      const body = (await answer.json()) as { balanced: { closing: boolean } };
      body.balanced.closing = false;
      await route.fulfill({ response: answer, json: body });
    });
    await page.goto('/reportes/balanza');
    await expect(page.getByTestId('unbalanced')).toContainText('no cuadra');
    await expect(page.getByTestId('trial-balance')).toBeVisible();
  });

  test('TC-FIN-002-01 journal book on screen', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    const concept = `e2e libro diario ${Date.now()}`;
    const entry = await postEntry(page, concept, today(), 'FAC-E2E-001');
    // Whoever posted an entry cannot void it (BR-APR-007): the finance manager does.
    await voidEntry(await personPage(browser, USERS.finance), entry);
    await openMenuEntry(page, 'journal-book');
    await expect(page.getByRole('heading', { name: 'Libro diario' })).toBeVisible();
    await loadAll(page);

    // The voided entry and its reversal are both in the book, each with its two lines.
    const original = page.locator(`tbody[data-number="${entry.number}"]`);
    await expect(original).toContainText(concept);
    await expect(original).toContainText('Anulada');
    // The voided entry shows its own reference; its reversal is named from its link to it (UC-JRN-001, P2 of 2026-11-20).
    await expect(original.getByTestId('reference')).toHaveText('Referencia FAC-E2E-001');
    // Its header, its two lines and its sums (P6 of 2026-11-20: "SUMAS IGUALES", as the prototype closes each entry).
    await expect(original.locator('tr')).toHaveCount(4);
    await expect(original.getByTestId('entry-sums')).toContainText('Sumas iguales');
    await expect(original.getByTestId('entry-sums')).toContainText('125.00');
    await expect(original).toContainText('Caja Tienda');
    const reversal = page.locator('tbody').filter({ hasText: `Reversión de ${entry.number}` });
    await expect(reversal).toHaveCount(1);
    await expect(reversal.locator('tr')).toHaveCount(4);
    // In the order they were posted (P7 of 2026-11-20): the reversal comes after the entry it reverses, by posting order, not by number.
    const numbers = await page
      .locator('tbody[data-number]')
      .evaluateAll((bodies) => bodies.map((body) => body.getAttribute('data-number')));
    const reversalNumber = await reversal.getAttribute('data-number');
    expect(numbers.indexOf(reversalNumber)).toBeGreaterThan(numbers.indexOf(entry.number));
    // The totals of the range: debits equal credits.
    const totals = page.getByTestId('totals').locator('dd');
    expect(await totals.nth(0).innerText()).toBe(await totals.nth(1).innerText());

    // The CSV is the same range, as a file.
    const download = page.waitForEvent('download');
    await page.getByTestId('csv').getByRole('button').click();
    expect((await download).suggestedFilename()).toMatch(/^libro-diario-\d{4}-\d{2}-\d{2}-\d{4}-\d{2}-\d{2}\.csv$/);
    // After the 15 minutes of the access token the download renews the session by itself, like any other request.
    await expireAccessToken(page.context());
    const renewed = page.waitForEvent('download');
    await page.getByTestId('csv').getByRole('button').click();
    expect((await renewed).suggestedFilename()).toMatch(/^libro-diario-/);

    // On paper: the heading with the company and the range, and none of the application around it.
    await page.emulateMedia({ media: 'print' });
    await expect(page.getByTestId('print-head')).toContainText('Empresa Demo, S.A.');
    await expect(page.getByTestId('print-head')).toContainText('Libro diario');
    await expect(page.locator('bba-sidenav')).toBeHidden();
    await expect(page.getByTestId('csv')).toBeHidden();
    await expect(original).toBeVisible();
    await page.emulateMedia({ media: 'screen' });

    // A range the API would refuse is said on the screen, without asking.
    await page.goto('/reportes/libro-diario?desde=2026-03-01&hasta=2026-02-01');
    await expect(page.getByTestId('range-problem')).toContainText('posterior');
  });

  test('TC-FIN-003-01 general ledger on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    const concept = `e2e libro mayor ${Date.now()}`;
    const entry = await postEntry(page, concept);
    await openMenuEntry(page, 'general-ledger');
    await expect(page.getByRole('heading', { name: 'Libro mayor' })).toBeVisible();
    await expect(page.getByTestId('choose-account')).toBeVisible();

    const box = page.getByRole('combobox', { name: 'Cuenta' });
    await box.fill('Caja Tienda');
    await page.getByRole('option').filter({ hasText: '111010101' }).click();
    await expect(page.getByTestId('ledger-account')).toContainText('111010101');
    await expect(page.getByTestId('opening')).toContainText('Saldo anterior');
    await loadAll(page);

    // The entry just posted credits cash 125.00; the last balance on screen is the closing balance.
    const table = page.getByTestId('general-ledger');
    const line = table.locator(`tr[data-number="${entry.number}"]`);
    await expect(line).toContainText(concept);
    await expect(line.locator('td.num').nth(1)).toHaveText('125.00');
    const closing = await lastCell(page.getByTestId('totals'));
    expect(await lastCell(table.locator('tbody tr').last())).toBe(closing);

    // The account and the range are in the URL: a reload shows the same book, with the account named in the box.
    await page.reload();
    await expect(page.getByTestId('ledger-account')).toContainText('Caja Tienda');
    await expect(page.getByRole('combobox', { name: 'Cuenta' })).toHaveValue(/111010101/);
    // The number opens the entry.
    await loadAll(page);
    await page.getByRole('link', { name: entry.number }).click();
    await expect(page).toHaveURL(new RegExp(`/contabilidad/partidas/${entry.id}`));
  });

  test('TC-FIN-010-01 every account on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    const concept = `e2e mayor general ${Date.now()}`;
    const entry = await postEntry(page, concept);
    await openMenuEntry(page, 'general-ledger');
    await expect(page.getByRole('heading', { name: 'Libro mayor' })).toBeVisible();

    // The accounts with an opening or a movement (V338: "Con saldo o movimiento", the former "Todas las cuentas"): a block per
    // account, each opening with its balance before the range.
    await choose(page, page.getByTestId('scope'), 'Con saldo o movimiento');
    await expect(page).toHaveURL(/alcance=movimiento/);
    const book = page.getByTestId('general-ledger-book');
    await expect(book.locator('tbody.block').first().getByTestId('block-opening')).toContainText('Saldo anterior');

    // A range of codes: a grouping code takes its descendants (BR-FIN-011), so 111 to 112 holds cash and not the suppliers.
    await choose(page, page.getByTestId('scope'), 'Rango de cuentas');
    await page.getByTestId('code-from').getByRole('textbox').fill('111');
    await page.getByTestId('code-to').getByRole('textbox').fill('112');
    await expect(page).toHaveURL(/alcance=rango/);
    await expect(page).toHaveURL(/codigoDesde=111(&|$)/);
    await expect(page).toHaveURL(/codigoHasta=112(&|$)/);
    await loadAll(page);
    const cash = book.locator('tbody[data-code="111010101"]');
    await expect(cash.first()).toContainText('Caja Tienda');
    await expect(book.locator('tbody[data-code="211010101"]')).toHaveCount(0);
    // The entry just posted credits cash 125.00; the block's last balance is its closing ("Totales · saldo final").
    const line = cash.locator(`tr[data-number="${entry.number}"]`);
    await expect(line.locator('td.num').nth(1)).toHaveText('125.00');
    const last = cash.last();
    await expect(last.getByTestId('block-totals')).toContainText('Totales · saldo final');
    const rows = last.locator('tr:not([data-testid="block-totals"])');
    expect(await lastCell(rows.last())).toBe(await lastCell(last.getByTestId('block-totals')));

    // The scope and the codes are in the URL: a reload shows the same book.
    await page.reload();
    await expect(page.getByTestId('scope')).toContainText('Rango de cuentas');
    await expect(page.getByTestId('code-from').getByRole('textbox')).toHaveValue('111');
    await expect(book.locator('tbody[data-code="111010101"]').first()).toBeVisible();
    // A start above the end that does not lie under it is said on the screen, without asking.
    await page.getByTestId('code-from').getByRole('textbox').fill('113');
    await expect(page.getByTestId('codes-problem')).toContainText('posterior');
  });

  test('TC-FIN-004-01 income statement on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    // An entry in an earlier month of this year, so a comparative of this year's months has data (the seeds open all its months).
    const year = Number(today().slice(0, 4));
    const earlier = Math.max(1, Number(today().slice(5, 7)) - 1);
    const statementMonth = earlier + 1;
    await postEntry(page, `e2e comparativo ${Date.now()}`, `${year}-${String(earlier).padStart(2, '0')}-01`);
    await openMenuEntry(page, 'income-statement');
    await expect(page.getByRole('heading', { name: 'Estado de resultados' })).toBeVisible();
    await expect(page.getByTestId('preliminary')).toContainText('Preliminar');

    const table = page.getByTestId('income-statement');
    for (const [key, label] of [
      ['GROSS_SALES', 'Ventas brutas'],
      ['NET_SALES', 'Ventas netas'],
      ['GROSS_PROFIT', 'Utilidad bruta'],
      ['OPERATING_RESULT', 'Resultado de operación'],
      ['RESULT_BEFORE_TAX', 'Resultado antes de ISR']
    ]) {
      await expect(table.locator(`tr[data-key="${key}"]`)).toContainText(label);
    }
    await expect(table.locator('tr[data-key]')).toHaveCount(11);
    // The comparative is shown by default (BR-FIN-010): the same months a year earlier, with nothing posted there.
    await expect(table.getByTestId('compare-head')).toContainText('Sin datos');
    await expect(table.locator('tr[data-key="RESULT_BEFORE_TAX"] td.compared')).toHaveText('—');
    // With nothing to compare the variation columns are not drawn: the header says why (REP-05).
    await expect(table.locator('tr[data-key="RESULT_BEFORE_TAX"] td.variation-percent')).toHaveCount(0);
    // The range is kept in the URL.
    await choose(page, page.getByTestId('from'), 'Marzo');
    await expect(page).toHaveURL(/de=3/);
    await expect(table.locator('tr[data-key="RESULT_BEFORE_TAX"]')).toBeVisible();

    // Another period: the months of this year before the statement's, kept in the URL, with figures.
    await page.goto(`/reportes/estado-de-resultados?anio=${year}&de=${statementMonth}&a=${statementMonth}`);
    await choose(page, page.getByTestId('compare'), 'Otro período');
    await expect(page).toHaveURL(new RegExp(`comparar=${year}-01(%3A|:)${year}-${String(statementMonth - 1).padStart(2, '0')}`));
    await expect(table.getByTestId('compare-head')).toContainText('Comparativo');
    await expect(table.locator('thead')).toContainText('Variación');
    await expect(table.locator('thead')).toContainText('Var. %');
    await expect(table.locator('tr[data-key="RESULT_BEFORE_TAX"] td.compared')).not.toHaveText('—');

    // Without a comparative: one column of amounts.
    await choose(page, page.getByTestId('compare'), 'Sin comparativo');
    await expect(page).toHaveURL(/comparar=no/);
    await expect(table.getByTestId('compare-head')).toHaveCount(0);
    await expect(table.locator('tr[data-key="RESULT_BEFORE_TAX"] td')).toHaveCount(1);
  });

  test('TC-FIN-004-14 income statement by dimension, with its named rows', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'income-statement');
    await expect(page.getByRole('heading', { name: 'Estado de resultados' })).toBeVisible();
    const table = page.getByTestId('income-statement');
    // BR-FIN-017's named rows inside gross sales, cost of sales and operating expenses (the V41 chart has accounts under 41101, 51101 and 612).
    await expect(table.locator('tr[data-group="GOODS_SALES"]')).toContainText('Ventas de bienes y productos');
    await expect(table.locator('tr[data-group="SERVICE_INCOME"]')).toContainText('Ingresos por servicios y arrendamientos');
    await expect(table.locator('tr[data-group="OPERATING_612"]')).toContainText('Gastos de operación');
    await expect(page.getByTestId('filtered')).toHaveCount(0);

    // A branch narrows the figures to the lines that carry it: the answer says so, and the choice is in the URL.
    await page.getByTestId('filter-branch').locator('mat-select').click();
    await page.getByRole('option').nth(1).click();
    await expect(page.getByRole('listbox')).toHaveCount(0);
    await expect(page.getByTestId('filtered')).toContainText('Las cifras son las de las líneas');
    await expect(page).toHaveURL(/sucursal=/);
    await expect(table.locator('tr[data-key="RESULT_BEFORE_TAX"]')).toBeVisible();
    // A reload keeps the filter, and "Todas" takes it away.
    await page.reload();
    await expect(page.getByTestId('filtered')).toBeVisible();
    await page.getByTestId('filter-branch').locator('mat-select').click();
    await page.getByRole('option', { name: 'Todas', exact: true }).click();
    await expect(page.getByTestId('filtered')).toHaveCount(0);
    await expect(page).not.toHaveURL(/sucursal=/);
  });

  test('TC-FIN-001-17 "Detalle: Todas las cuentas" in the trial balance', async ({ page }) => {
    await signIn(page, USERS.admin);
    await postEntry(page, `e2e balanza todas ${Date.now()}`);
    await openMenuEntry(page, 'trial-balance');
    await expect(page.getByRole('heading', { name: 'Balanza de comprobación' })).toBeVisible();
    const table = page.getByTestId('trial-balance');
    await choose(page, page.getByTestId('level'), 'Nivel 6');
    await expect(table.locator('tr[data-code="111010101"]')).toBeVisible();
    const withActivity = await table.locator('tbody tr').count();
    const totals = await page.getByTestId('totals').textContent();

    // Every posting account is a row, the idle ones with zeros; the choice is in the URL and the totals do not change.
    await choose(page, page.getByTestId('detail'), 'Todas las cuentas');
    await expect(page).toHaveURL(/detalle=todas/);
    await expect(async () => {
      expect(await table.locator('tbody tr').count()).toBeGreaterThan(withActivity);
    }).toPass();
    await expect(page.getByTestId('totals')).toHaveText(totals ?? '');
    await expect(page.getByTestId('unbalanced')).toHaveCount(0);
    await page.reload();
    await expect(page.getByTestId('detail')).toContainText('Todas las cuentas');
    await expect(table.locator('tbody tr').nth(withActivity)).toBeVisible();

    await choose(page, page.getByTestId('detail'), 'Con saldo o movimiento');
    await expect(page).not.toHaveURL(/detalle=/);
    await expect(table.locator('tbody tr')).toHaveCount(withActivity);
  });

  test('TC-FIN-001-15 trial balance by dimension, with no warning of a mismatch', async ({ page }) => {
    await signIn(page, USERS.admin);
    await postEntry(page, `e2e balanza por sucursal ${Date.now()}`);
    await openMenuEntry(page, 'trial-balance');
    await expect(page.getByRole('heading', { name: 'Balanza de comprobación' })).toBeVisible();
    await expect(page.getByTestId('trial-balance')).toBeVisible();
    await expect(page.getByTestId('filtered')).toHaveCount(0);

    // A branch narrows the figures to the lines that carry it: the answer says so, the choice is in the URL, and the lines of one
    // branch are not expected to balance, so no warning of a mismatch is shown (BR-FIN-016).
    await chooseFirstBranch(page);
    await expect(page.getByTestId('filtered')).toContainText('Las cifras son las de las líneas');
    await expect(page).toHaveURL(/sucursal=/);
    await expect(page.getByTestId('unbalanced')).toHaveCount(0);
    await expect(page.getByTestId('totals').or(page.locator('bba-empty-state'))).toBeVisible();
    // A reload keeps the filter and the CSV carries it; "Todas" takes it away.
    await page.reload();
    await expect(page.getByTestId('filtered')).toBeVisible();
    const download = page.waitForEvent('download');
    const request = page.waitForRequest((r) => r.url().includes('/reports/trial-balance') && r.url().includes('branchId='));
    await page.getByTestId('csv').getByRole('button').click();
    expect((await download).suggestedFilename()).toMatch(/^balanza-/);
    await request;
    await clearBranch(page);
    await expect(page.getByTestId('filtered')).toHaveCount(0);
    await expect(page).not.toHaveURL(/sucursal=/);
  });

  test('TC-FIN-002-13 an entry number opens the entry, for who may read the journal', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    const entry = await postEntry(page, `e2e libro enlaces ${Date.now()}`);
    const book = async (who: Page): Promise<Locator> => {
      await who.goto(`/reportes/libro-diario?desde=${today()}&hasta=${today()}`);
      await expect(who.getByRole('heading', { name: 'Libro diario' })).toBeVisible();
      await loadAll(who);
      return who.locator(`tbody[data-number="${entry.number}"]`);
    };

    // The accountant follows the number to the entry; the book offers "Consultar partidas".
    const accountant = await personPage(browser, USERS.contador);
    const posted = await book(accountant);
    await expect(accountant.getByTestId('search-entries')).toBeVisible();
    await posted.getByTestId('entry-link').click();
    await expect(accountant).toHaveURL(new RegExp(`/contabilidad/partidas/${entry.id}`));

    // The treasurer reads reports and not the journal: plain numbers, and no search.
    const treasury = await personPage(browser, USERS.treasury);
    const plain = await book(treasury);
    await expect(plain.locator('.mono').first()).toHaveText(entry.number);
    await expect(treasury.getByTestId('entry-link')).toHaveCount(0);
    await expect(treasury.getByTestId('search-entries')).toHaveCount(0);
  });

  test('TC-FIN-002-12 journal book by dimension, from its first page', async ({ page }) => {
    await signIn(page, USERS.admin);
    const entry = await postEntry(page, `e2e libro por sucursal ${Date.now()}`);
    await openMenuEntry(page, 'journal-book');
    await expect(page.getByRole('heading', { name: 'Libro diario' })).toBeVisible();
    await loadAll(page);
    const posted = page.locator(`tbody[data-number="${entry.number}"]`);
    await expect(posted.getByTestId('entry-sums')).toContainText('Sumas iguales');
    await expect(page.getByTestId('filtered')).toHaveCount(0);

    // The entry carries no branch, so a branch filter leaves it out; the lines that stay do not repeat the entry's sums.
    await chooseFirstBranch(page);
    await expect(page.getByTestId('filtered')).toContainText('Las cifras son las de las líneas');
    await expect(page).toHaveURL(/sucursal=/);
    await expect(page.getByTestId('entry-sums')).toHaveCount(0);
    await loadAll(page);
    await expect(posted).toHaveCount(0);
    await expect(page.getByTestId('range-problem')).toHaveCount(0);

    // A reload keeps the filter; "Todas" starts again from the first page with the entry back.
    await page.reload();
    await expect(page.getByTestId('filtered')).toBeVisible();
    await clearBranch(page);
    await expect(page.getByTestId('filtered')).toHaveCount(0);
    await loadAll(page);
    await expect(posted.getByTestId('entry-sums')).toBeVisible();
  });

  test('TC-FIN-005-12 balance sheet by dimension, with no warning of a difference', async ({ page }) => {
    await signIn(page, USERS.admin);
    await postEntry(page, `e2e balance por sucursal ${Date.now()}`);
    await openMenuEntry(page, 'balance-sheet');
    await expect(page.getByRole('heading', { name: 'Balance general' })).toBeVisible();
    await expect(page.getByTestId('assets')).toBeVisible();
    await expect(page.getByTestId('filtered')).toHaveCount(0);

    await chooseFirstBranch(page);
    await expect(page.getByTestId('filtered')).toContainText('Las cifras son las de las líneas');
    await expect(page).toHaveURL(/sucursal=/);
    // The lines of one branch need not balance: the sheet says it is filtered, not that it differs.
    await expect(page.getByTestId('unbalanced')).toHaveCount(0);
    await expect(page.getByTestId('assets').locator('tr[data-key="totalAssets"]')).toBeVisible();
    await page.reload();
    await expect(page.getByTestId('filtered')).toBeVisible();
    await clearBranch(page);
    await expect(page.getByTestId('filtered')).toHaveCount(0);
    await expect(page).not.toHaveURL(/sucursal=/);
  });

  test('TC-FIN-004-16 income statement: the operating expense accounts, collapsed', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    const commission = await postCommission(page, `e2e comisiones ${Date.now()}`);
    try {
      await openMenuEntry(page, 'income-statement');
      await expect(page.getByRole('heading', { name: 'Estado de resultados' })).toBeVisible();
      const list = page.getByTestId('operating-accounts');
      await expect(list).toBeVisible();
      // Closed at first: only its summary shows.
      await expect(list.getByTestId('operating-accounts-table')).toBeHidden();
      await list.getByText('Ver cuentas de gastos de operación').click();
      const table = list.getByTestId('operating-accounts-table');
      await expect(table.locator('thead')).toContainText('N.º de cuenta');
      await expect(table.locator('thead')).toContainText('Descripción de la cuenta');
      await expect(table.locator('thead')).toContainText('Gasto del período');
      const row = table.locator(`tr[data-code="${COMMISSIONS}"]`);
      await expect(row).toContainText('Comisiones');
      await expect(row).toContainText('125.00');
      // Every row is a 612 account.
      const codes = await table.locator('tbody tr').evaluateAll((rows) => rows.map((r) => r.getAttribute('data-code') ?? ''));
      expect(codes.length).toBeGreaterThan(0);
      expect(codes.every((code) => code.startsWith('612'))).toBe(true);

      // The entry has no branch: a branch filter leaves its account out of the list.
      await chooseFirstBranch(page);
      await expect(page.getByTestId('filtered')).toBeVisible();
      await expect(page.locator(`tr[data-code="${COMMISSIONS}"]`)).toHaveCount(0);
      await clearBranch(page);
      await expect(page.getByTestId('filtered')).toHaveCount(0);
    } finally {
      // Whoever posted an entry cannot void it (BR-APR-007): the finance manager does, so the 612 account nets to zero again.
      await voidEntry(await personPage(browser, USERS.finance), commission);
    }
  });

  test('TC-FIN-010-14 "Alcance: Todas las cuentas" shows an account without movement', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'general-ledger');
    await expect(page.getByRole('heading', { name: 'Libro mayor' })).toBeVisible();
    // "Todas las cuentas" lists every posting account of the chart (`accounts=ALL`): an account nothing posted to is a block of its
    // own, found by loading the pages.
    await choose(page, page.getByTestId('scope'), 'Todas las cuentas');
    await expect(page).toHaveURL(/alcance=todas/);
    const book = page.getByTestId('general-ledger-book');
    await expect(book).toBeVisible();
    await loadAll(page);
    const idle = book.locator('tbody[data-code="111010206"]');
    await expect(idle).toContainText('Sin movimiento');
    await expect(idle.getByTestId('block-idle')).toBeVisible();
    await expect(idle.getByTestId('block-totals')).toHaveCount(0);

    // "Con saldo o movimiento" is the former "Todas las cuentas": no idle block.
    await choose(page, page.getByTestId('scope'), 'Con saldo o movimiento');
    await expect(page).toHaveURL(/alcance=movimiento/);
    await loadAll(page);
    await expect(book.locator('tbody[data-code="111010206"]')).toHaveCount(0);
    await expect(book.getByTestId('block-idle')).toHaveCount(0);
  });

  test('TC-FIN-003-12 general ledger by branch, with its branch and business line columns', async ({ page }) => {
    await signIn(page, USERS.admin);
    const entry = await postEntry(page, `e2e mayor por sucursal ${Date.now()}`);
    await openMenuEntry(page, 'general-ledger');
    await choose(page, page.getByTestId('scope'), 'Con saldo o movimiento');
    const book = page.getByTestId('general-ledger-book');
    await expect(book.locator('thead')).toContainText('Sucursal');
    await expect(book.locator('thead')).toContainText('Línea de negocio');
    await loadAll(page);
    // The entry has no branch: its line says "Sin asignar" and a branch filter leaves it out (BR-FIN-016).
    const cash = book.locator('tbody[data-code="111010101"]').first();
    await expect(cash.locator(`tr[data-number="${entry.number}"]`).getByTestId('line-branch')).toContainText('Sin asignar');
    await page.getByTestId('filter-branch').locator('mat-select').click();
    await page.getByRole('option').nth(1).click();
    await expect(page.getByRole('listbox')).toHaveCount(0);
    await expect(page.getByTestId('filtered')).toBeVisible();
    await expect(page.locator(`tr[data-number="${entry.number}"]`)).toHaveCount(0);
  });

  test('TC-FIN-005-01 balance sheet on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    // An entry in an earlier month of this year too, so a comparative at that month has data (the seeds open all its months).
    const year = Number(today().slice(0, 4));
    const earlier = Math.max(1, Number(today().slice(5, 7)) - 1);
    await postEntry(page, `e2e balance anterior ${Date.now()}`, `${year}-${String(earlier).padStart(2, '0')}-01`);
    await postEntry(page, `e2e balance ${Date.now()}`);
    await openMenuEntry(page, 'balance-sheet');
    await expect(page.getByRole('heading', { name: 'Balance general' })).toBeVisible();
    await expect(page.getByTestId('preliminary')).toContainText('Preliminar');

    const assets = page.getByTestId('assets');
    const others = page.getByTestId('liabilities');
    /** A row's amount at the cut: its first figure, the comparative's columns after it. */
    const current = (row: Locator): Promise<string> => row.locator('td.current').innerText();
    await expect(assets.locator('tr[data-key="CURRENT_ASSETS"]')).toContainText('Activo corriente');
    await expect(others.locator('tr[data-key="CURRENT_LIABILITIES"]')).toContainText('Pasivo corriente');
    await expect(others.locator('tr[data-key="yearResult"]')).toContainText('Resultado del ejercicio');
    await expect(others.locator('tr[data-key="priorYearsResult"]')).toContainText('Resultados de ejercicios anteriores');
    // Both sides are equal and nothing warns.
    expect(await current(assets.locator('tr[data-key="totalAssets"]'))).toBe(
      await current(others.locator('tr[data-key="totalLiabilitiesAndEquity"]'))
    );
    await expect(page.getByTestId('unbalanced')).toHaveCount(0);
    // The comparative is shown by default (BR-FIN-010): December of the year before, with nothing posted then.
    await expect(assets.getByTestId('compare-head')).toContainText('Sin datos');
    await expect(assets.locator('tr[data-key="totalAssets"] td.compared')).toHaveText('—');

    // The detail rows follow the level (P3 of 2026-11-20): level 4 by default, cash under 11101; at level 6 the account itself.
    await expect(assets).toContainText('11101');
    const total = await current(assets.locator('tr[data-key="totalAssets"]'));
    await choose(page, page.getByTestId('level'), 'Nivel 6');
    await expect(page).toHaveURL(/nivel=6/);
    await expect(assets).toContainText('111010101');
    expect(await current(assets.locator('tr[data-key="totalAssets"]'))).toBe(total);

    // Another month of this year: kept in the URL, with figures and variations; the totals at the cut do not change.
    await choose(page, page.getByTestId('compare'), 'Otro mes');
    await expect(page).toHaveURL(/comparar=\d{4}-\d{2}(&|$)/);
    await expect(assets.getByTestId('compare-head')).toContainText('Comparativo');
    await expect(assets.locator('tr[data-key="totalAssets"] td.compared')).not.toHaveText('—');
    await expect(assets.locator('tr[data-key="totalAssets"] td.variation')).not.toHaveText('');
    expect(await current(assets.locator('tr[data-key="totalAssets"]'))).toBe(total);

    // Without a comparative: one column of amounts.
    await choose(page, page.getByTestId('compare'), 'Sin comparativo');
    await expect(page).toHaveURL(/comparar=no/);
    await expect(assets.getByTestId('compare-head')).toHaveCount(0);
    await expect(assets.locator('tr[data-key="totalAssets"] td')).toHaveCount(1);
    expect(await lastCell(assets.locator('tr[data-key="totalAssets"]'))).toBe(total);

    // The warning of a balance sheet whose sides differ: unreachable with real data, so the answer is changed on its way to the
    // browser to see it.
    await page.route('**/api/v1/reports/balance-sheet*', async (route) => {
      const answer = await route.fetch();
      const body = (await answer.json()) as { balanced: boolean; difference: number };
      await route.fulfill({ response: answer, json: { ...body, balanced: false, difference: 12345 } });
    });
    await page.reload();
    await expect(page.getByTestId('unbalanced')).toContainText('123.45');
  });

  test('TC-FIN-006-01 changes in equity on screen', async ({ page }) => {
    await signIn(page, USERS.admin);
    await openMenuEntry(page, 'equity-changes');
    await expect(page.getByRole('heading', { name: 'Estado de cambios en el patrimonio' })).toBeVisible();
    await expect(page.getByTestId('preliminary')).toContainText('Preliminar');

    const table = page.getByTestId('equity-changes');
    await expect(table.locator('tr[data-key="opening"]')).toContainText('Patrimonio inicial');
    await expect(table.locator('tr[data-key="movements"]')).toContainText('Movimientos del período');
    await expect(table.locator('tr[data-key="result"]')).toContainText('Resultado del período');
    await expect(table.locator('tr[data-key="closing"]')).toContainText('Patrimonio final');
  });
});
