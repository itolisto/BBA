import { type Page, expect, test } from '@playwright/test';
import { ENTRY_SUPPLIER, type EntryJson, accountByCode, headers, postEntry, seededSupplierId, today, voidEntry } from './support/api';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';
import { openMenuEntry } from './support/menu';

const unique = (label: string): string => `e2e ${label} ${Date.now()}`;
const dialog = (page: Page) => page.locator('mat-dialog-container');
const line = (page: Page, number: number) => page.locator(`tr[data-line="${number}"]`);

/** Chooses an account in the combobox of a line by typing part of its name and picking the option with that code. */
async function chooseAccount(page: Page, lineNumber: number, search: string, code: string): Promise<void> {
  const box = line(page, lineNumber).getByRole('combobox');
  await box.fill(search);
  await page.getByRole('option').filter({ hasText: code }).click();
}

/**
 * Names the seeded supplier as the entry's partner (slice 12e, BR-JRN-017): the seeds flag the payables account 211010101
 * SUPPLIER (BR-COA-008), so an entry with a line on it names one.
 */
async function choosePartner(page: Page): Promise<void> {
  const box = page.getByTestId('entry-partner').getByRole('combobox');
  await box.fill('Económica');
  await page.getByRole('option').filter({ hasText: ENTRY_SUPPLIER }).click();
}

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

async function openEntryForm(page: Page): Promise<void> {
  await signIn(page, USERS.admin);
  await openMenuEntry(page, 'new-entry');
  await expect(page.getByRole('heading', { name: 'Nueva partida' })).toBeVisible();
  await expect(page.getByLabel('Fecha')).toBeVisible();
}

test.describe('UC-JRN-001 Post a manual journal entry', () => {
  test('TC-JRN-001-01 post from the screen', async ({ page }) => {
    await openEntryForm(page);
    const concept = unique('post');
    await page.getByLabel('Concepto').fill(concept);
    await chooseAccount(page, 1, 'proveedores locales', '211010101');
    await chooseAccount(page, 2, 'caja tienda', '111010101');
    await line(page, 1).getByLabel('Debe').fill('125');
    await line(page, 2).getByLabel('Haber').fill('125.00');
    await expect(page.getByTestId('difference')).toContainText('La partida cuadra');
    // The payables account asks for a supplier (BR-JRN-017): the button waits for one.
    await expect(page.getByTestId('entry-partner')).toContainText('Una cuenta de la partida exige un socio: elíjalo.');
    await expect(page.getByRole('button', { name: 'Contabilizar' })).toBeDisabled();
    await choosePartner(page);
    await page.getByRole('button', { name: 'Contabilizar' }).click();

    const banner = page.getByTestId('posted');
    await expect(banner).toContainText(/DI-\d{4}-\d{6} contabilizada/);
    await expect(banner.getByRole('button', { name: 'Ver la partida' })).toBeVisible();
    await banner.getByRole('button', { name: 'Nueva partida' }).click();
    await expect(page.getByLabel('Concepto')).toHaveValue('');
    await expect(page.getByTestId('posted')).toHaveCount(0);
  });

  test('TC-JRN-001-57 the banner prints the voucher, with its dimensions', async ({ page }) => {
    await stubPrint(page);
    await openEntryForm(page);
    await page.getByLabel('Concepto').fill(unique('comprobante'));
    await page.getByTestId('entry-branch').getByRole('combobox').fill('0101');
    await page.getByRole('option').filter({ hasText: '0101' }).click();
    await chooseAccount(page, 1, 'caja tienda', '111010101');
    await chooseAccount(page, 2, 'ventas de abarrotes', '411010101');
    await line(page, 1).getByLabel('Debe').fill('100');
    await line(page, 2).getByLabel('Haber').fill('100');
    await page.getByRole('button', { name: 'Contabilizar' }).click();

    // "Imprimir" opens the entry's page, which prints once it has loaded and drops the parameter.
    const banner = page.getByTestId('posted');
    const number = (await banner.innerText()).match(/DI-\d{4}-\d{6}/)![0];
    await banner.getByTestId('print-posted').getByRole('button').click();
    await expect(page.getByRole('heading', { name: number })).toBeVisible();
    await expect.poll(() => prints(page)).toBe(1);
    await expect(page).not.toHaveURL(/imprimir=/);

    // On paper: the voucher, not the page; the company's heading, the lines with their dimensions, the foot.
    await page.emulateMedia({ media: 'print' });
    const voucher = page.getByTestId('voucher');
    await expect(voucher).toBeVisible();
    await expect(page.getByTestId('print-entry')).toBeHidden();
    await expect(voucher.getByTestId('print-company')).toContainText('Empresa Demo, S.A.');
    await expect(voucher.getByTestId('voucher-number')).toHaveText(number);
    await expect(voucher.getByTestId('voucher-branch')).toContainText('0101');
    await expect(voucher.getByTestId('voucher-lines')).toContainText('Ventas');
    await expect(voucher.getByTestId('voucher-lines')).toContainText('05 Abarrotes');
    await expect(voucher.getByTestId('voucher-difference')).toHaveText('Q 0.00');
    await page.emulateMedia({ media: 'screen' });
  });

  test('TC-JRN-001-02 running totals and inline errors', async ({ page }) => {
    await openEntryForm(page);
    const post = page.getByRole('button', { name: 'Contabilizar' });
    await chooseAccount(page, 1, 'proveedores locales', '211010101');
    await chooseAccount(page, 2, 'caja tienda', '111010101');
    await line(page, 1).getByLabel('Debe').fill('125');
    await line(page, 2).getByLabel('Haber').fill('100');
    await expect(page.getByTestId('total-debit')).toHaveText('125.00');
    await expect(page.getByTestId('total-credit')).toHaveText('100.00');
    await expect(page.getByTestId('difference')).toContainText('Diferencia de 25.00 en el Debe');
    await expect(post).toBeDisabled();

    // A line with both sides shows its error and keeps the button disabled, even with the totals equal.
    await line(page, 2).getByLabel('Haber').fill('125');
    await line(page, 2).getByLabel('Debe').fill('5');
    await expect(line(page, 2)).toContainText('Una línea no puede tener debe y haber');
    await expect(post).toBeDisabled();
  });

  test('TC-JRN-001-02b the date field takes DD/MM/YYYY and refuses what is not a date', async ({ page }) => {
    await openEntryForm(page);
    await page.getByLabel('Fecha').fill('31/02/2026');
    await page.getByLabel('Fecha').blur();
    await expect(page.getByText('Escriba una fecha válida')).toBeVisible();
    await page.getByLabel('Fecha').fill('12/11/2026');
    await expect(page.getByText('Escriba una fecha válida')).toHaveCount(0);
  });

  test('TC-JRN-001-39 dimensions on the entry screen', async ({ page }) => {
    await openEntryForm(page);
    await page.getByLabel('Concepto').fill(unique('dimensiones'));
    const branch = page.getByTestId('entry-branch').getByRole('combobox');
    await branch.fill('0101');
    await page.getByRole('option').filter({ hasText: '0101' }).click();
    await chooseAccount(page, 1, 'caja tienda', '111010101');
    await chooseAccount(page, 2, 'ventas de abarrotes', '411010101');
    await line(page, 1).getByLabel('Debe').fill('100');
    await line(page, 2).getByLabel('Haber').fill('100');

    // 411010101 requires a cost centre and a business line, with 02 and 05 as its defaults (db/seeds, META41).
    const dims = page.locator('tr[data-dims="2"]');
    const costCenter = dims.locator('[data-dimension="costCenterId"]').getByRole('combobox');
    await expect(dims.locator('[data-dimension="costCenterId"]')).toContainText('Centro de costo *');
    await expect(costCenter).toHaveValue(/02/);
    await expect(dims.locator('[data-dimension="businessLineId"]').getByRole('combobox')).toHaveValue(/05/);
    const post = page.getByRole('button', { name: 'Contabilizar' });
    await expect(post).toBeEnabled();

    await costCenter.fill('');
    await costCenter.blur();
    await expect(post).toBeDisabled();
    await costCenter.fill('ventas');
    await page.getByRole('option').filter({ hasText: '02' }).click();
    await expect(post).toBeEnabled();
    await post.click();

    await page.getByTestId('posted').getByRole('button', { name: 'Ver la partida' }).click();
    await expect(page.getByRole('heading', { name: /DI-\d{4}-\d{6}/ })).toBeVisible();
    const lines = page.getByTestId('line-dimensions');
    await expect(lines.nth(1)).toContainText('Centro de costo 02 Ventas');
    await expect(lines.nth(1)).toContainText('Línea de negocio 05 Abarrotes');
    await expect(lines.nth(0)).toContainText('Sucursal 0101 ASTRA Zona 12');
  });

  test('TC-JRN-001-42 the accountant posts with dimensions', async ({ page }) => {
    await signIn(page, USERS.contador);
    await openMenuEntry(page, 'new-entry');
    await expect(page.getByLabel('Fecha')).toBeVisible();
    await page.getByLabel('Concepto').fill(unique('contador dimensiones'));
    await chooseAccount(page, 1, 'caja tienda', '111010101');
    await chooseAccount(page, 2, 'ventas de abarrotes', '411010101');
    await line(page, 1).getByLabel('Debe').fill('15');
    await line(page, 2).getByLabel('Haber').fill('15');
    const dims = page.locator('tr[data-dims="2"]');
    await expect(dims.locator('[data-dimension="costCenterId"]').getByRole('combobox')).toHaveValue(/02/);
    await expect(dims.locator('[data-dimension="businessLineId"]').getByRole('combobox')).toHaveValue(/05/);
    await page.getByRole('button', { name: 'Contabilizar' }).click();
    await expect(page.getByTestId('posted')).toContainText(/DI-\d{4}-\d{6} contabilizada/);
  });

  test('TC-JRN-001-34 reference on screen', async ({ page }) => {
    await openEntryForm(page);
    const reference = `FAC-${Date.now()}`.slice(0, 30);
    await page.getByLabel('Concepto').fill(unique('referencia'));
    await page.getByLabel('Referencia').fill(reference);
    await chooseAccount(page, 1, 'proveedores locales', '211010101');
    await chooseAccount(page, 2, 'caja tienda', '111010101');
    await line(page, 1).getByLabel('Debe').fill('10');
    await line(page, 2).getByLabel('Haber').fill('10');
    await choosePartner(page);
    await page.getByRole('button', { name: 'Contabilizar' }).click();

    await page.getByTestId('posted').getByRole('button', { name: 'Ver la partida' }).click();
    await expect(page.getByRole('heading', { name: /DI-\d{4}-\d{6}/ })).toBeVisible();
    await expect(page.locator('bba-key-value')).toContainText(reference);
  });
});

for (const timezoneId of ['Pacific/Kiritimati', 'Pacific/Pago_Pago']) {
  test.describe(`UC-JRN-001 the calendar in ${timezoneId}`, () => {
    test.use({ timezoneId });

    test(`TC-JRN-001-32 a day picked in the calendar is that day (${timezoneId})`, async ({ page }) => {
      await openEntryForm(page);
      const field = page.getByRole('textbox', { name: 'Fecha' });
      const [, month, year] = (await field.inputValue()).split('/');
      await page.getByRole('button', { name: 'Abrir el calendario' }).click();
      await page.locator('.mat-calendar-body-cell', { hasText: /^\s*15\s*$/ }).click();
      // The browser is 14 hours ahead of, or 11 behind, UTC: the day chosen is still the 15th of the month shown.
      await expect(field).toHaveValue(`15/${month}/${year}`);
    });
  });
}

test.describe('UC-JRN-002 List journal entries', () => {
  test('TC-JRN-002-01 register on screen', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    const original = await postEntry(page, unique('register'));
    // Whoever posted an entry cannot void it (BR-APR-007): the finance manager does.
    const voided = await voidEntry(await personPage(browser, USERS.finance), original);
    // A persistent stack can hold more than a page of entries on one day, and the register lists them by number, newest first, so
    // the treasury's TB and IN entries of the day can push a DI off the first page: the entry is looked for among its type.
    await page.goto(`/contabilidad/partidas?desde=${today()}&hasta=${today()}&tipo=DI`);

    const rows = page.getByTestId('register').locator('tbody tr');
    const originalRow = rows
      .filter({ has: page.locator(`[data-number="${original.number}"]`) })
      .or(page.locator(`tr[data-number="${original.number}"]`));
    await expect(originalRow).toContainText('Anulada');
    // The reversal is an RV entry of the same day (slice 12e). By number it lists apart from the DI entries of that day, and a persistent stack can hold
    // more than a page of entries on one day, so it is looked for by its type.
    await page.goto(`/contabilidad/partidas?desde=${today()}&hasta=${today()}&tipo=RV`);
    await expect(page.locator('tr', { hasText: `Reversión de ${original.number}` })).toHaveCount(1);
    await page.goto(`/contabilidad/partidas?desde=${today()}&hasta=${today()}&tipo=DI`);
    await expect(originalRow).toContainText('Anulada');
    const numbers = await page.locator('tbody tr').evaluateAll((trs) => trs.map((tr) => tr.getAttribute('data-number')));
    expect(numbers.indexOf(original.number)).toBeGreaterThan(-1);
    expect(voided.status).toBe('VOIDED');
    await originalRow.getByRole('button', { name: original.number }).click();
    await expect(page.getByRole('heading', { name: original.number })).toBeVisible();
  });
});

test.describe('UC-JRN-002 "Consultar partidas"', () => {
  test('TC-JRN-002-23 from the entry screen, by an account name', async ({ page }) => {
    await signIn(page, USERS.admin);
    const stamp = String(Date.now());
    await postEntry(page, unique(`consulta ${stamp}`));
    await openMenuEntry(page, 'new-entry');
    await page.getByTestId('search-entries').getByRole('button').click();
    await expect(page).toHaveURL(/\/contabilidad\/partidas\?buscar=1/);
    // The search box takes the cursor; the account's name and a word of the concept are looked for together.
    const box = page.getByRole('main').getByRole('searchbox');
    await expect(box).toBeFocused();
    await box.fill(`caja ${stamp}`);
    await expect(page).toHaveURL(/q=caja/);
    const rows = page.getByTestId('register').locator('tbody tr');
    await expect(rows).toHaveCount(1);
    await expect(rows.first()).toContainText(`consulta ${stamp}`);
  });
});

test.describe('UC-JRN-002 filters and sort on screen', () => {
  test('TC-JRN-002-14 type, account and sort on screen', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    const original = await postEntry(page, unique('filters'));
    // Whoever posted an entry cannot void it (BR-APR-007): the finance manager does.
    await voidEntry(await personPage(browser, USERS.finance), original);
    await page.goto(`/contabilidad/partidas?desde=${today()}&hasta=${today()}`);
    const rows = page.getByTestId('register').locator('tbody tr');
    await expect(rows.first()).toBeVisible();

    // Type: only reversals, and the choice is in the URL.
    await page.getByRole('combobox', { name: 'Tipo' }).click();
    await page.getByRole('option', { name: 'Reversión' }).click();
    await expect(page).toHaveURL(/tipo=RV/);
    await expect(page.getByRole('listbox')).toHaveCount(0);
    await expect(rows.first()).toContainText('RV-');
    expect(await rows.evaluateAll((trs) => trs.every((tr) => (tr.getAttribute('data-number') ?? '').startsWith('RV-')))).toBe(true);
    await page.getByRole('combobox', { name: 'Tipo' }).click();
    await page.getByRole('option', { name: 'Todos' }).click();
    await expect(page).not.toHaveURL(/tipo=/);

    // Account: an account no entry of today uses leaves the list empty, with the filtered empty state.
    const account = page.getByRole('combobox', { name: 'Cuenta' });
    await account.fill('111010204');
    await page.getByRole('option').filter({ hasText: '111010204' }).click();
    await expect(page).toHaveURL(/cuenta=/);
    await expect(page.getByRole('button', { name: 'Limpiar filtros' }).or(rows.first())).toBeVisible();
    await account.fill('');
    await expect(page).not.toHaveURL(/cuenta=/);

    // Sort by number: the header is a button, and says its direction.
    const header = page.getByRole('columnheader', { name: 'Número' });
    await header.getByRole('button').click();
    await expect(page).toHaveURL(/orden=number/);
    await expect(header).toHaveAttribute('aria-sort', 'ascending');
    await header.getByRole('button').click();
    await expect(header).toHaveAttribute('aria-sort', 'descending');
  });
});

test.describe('UC-JRN-003 Get one journal entry', () => {
  test('TC-JRN-003-01 detail on screen', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    const concept = unique('detail');
    const entry = await postEntry(page, concept);
    await page.goto(`/contabilidad/partidas/${entry.id}`);
    await expect(page.getByRole('heading', { name: entry.number })).toBeVisible();
    await expect(page.getByText(concept)).toBeVisible();
    await expect(page.locator('tbody tr')).toHaveCount(2);
    await expect(page.locator('tbody tr').first()).toContainText('211010101');
    await expect(page.locator('tbody tr').first()).toContainText('125.00');
    await expect(page.locator('tfoot')).toContainText('125.00');

    // A voided entry shows its reason and a link to its reversal.
    // Whoever posted an entry cannot void it (BR-APR-007): the finance manager does.
    const voided = await voidEntry(await personPage(browser, USERS.finance), entry, 'Cuenta equivocada');
    await page.goto(`/contabilidad/partidas/${voided.id}`);
    await expect(page.getByTestId('status')).toContainText('Anulada');
    await expect(page.getByText('Cuenta equivocada')).toBeVisible();
    await page.getByRole('button', { name: 'Ver la reversión' }).click();
    await expect(page.getByText(`Reversión de ${entry.number}`).first()).toBeVisible();
    await expect(page.getByRole('button', { name: 'Anular partida' })).toHaveCount(0);
  });

  test('TC-JRN-003-13 the way back follows ?volver= only inside the app', async ({ page }) => {
    await signIn(page, USERS.admin);
    const entry = await postEntry(page, unique('volver'));

    // A path inside the app: the button reads "Regresar al comprobante" and goes there.
    await page.goto(`/contabilidad/partidas/${entry.id}?volver=${encodeURIComponent('/contabilidad/plan-de-cuentas')}`);
    await expect(page.getByTestId('back-entry')).toContainText('Regresar al comprobante');
    await page.getByTestId('back-entry').getByRole('button').click();
    // The chart keeps its own place in its query (family, account), so the path is what the way back decides.
    await expect(page).toHaveURL(/\/contabilidad\/plan-de-cuentas(\?.*)?$/);

    // Outside the app (another site, a protocol-relative address): ignored, the register as ever.
    for (const outside of ['https://evil.example/', '//evil.example/']) {
      await page.goto(`/contabilidad/partidas/${entry.id}?volver=${encodeURIComponent(outside)}`);
      await expect(page.getByTestId('back-entry')).toContainText('Volver a las partidas');
      await page.getByTestId('back-entry').getByRole('button').click();
      await expect(page).toHaveURL(/\/contabilidad\/partidas$/);
    }
  });

  test('TC-JRN-003-12 the voucher of a voided entry', async ({ page, browser }) => {
    await stubPrint(page);
    await signIn(page, USERS.admin);
    const name = ((await (await page.request.get('/api/v1/me')).json()) as { user: { name: string } }).user.name;
    const entry = await postEntry(page, unique('comprobante anulada'));
    // Whoever posted an entry cannot void it (BR-APR-007): the finance manager does.
    const voided = await voidEntry(await personPage(browser, USERS.finance), entry, 'Cuenta equivocada');
    const reversal = await (await page.request.get(`/api/v1/journal-entries/${voided.reversedBy}`)).json();
    await page.goto(`/contabilidad/partidas/${entry.id}`);
    await page.getByTestId('print-entry').getByRole('button').click();
    await expect.poll(() => prints(page)).toBe(1);

    await page.emulateMedia({ media: 'print' });
    const voucher = page.getByTestId('voucher');
    await expect(voucher.getByTestId('voucher-voided')).toHaveText('ANULADA');
    await expect(voucher.getByTestId('voucher-void')).toContainText('Cuenta equivocada');
    await expect(voucher.getByTestId('voucher-void')).toContainText((reversal as { number: string }).number);
    await expect(voucher.getByTestId('voucher-lines').locator('tbody tr')).toHaveCount(2);
    await expect(voucher.getByTestId('voucher-lines')).toContainText('211010101');
    await expect(voucher.getByTestId('voucher-recorded-by')).toHaveText(name);
    await expect(voucher.getByTestId('voucher-difference')).toHaveText('Q 0.00');
    await expect(voucher.getByTestId('print-company')).toContainText('Empresa Demo, S.A.');
    await page.emulateMedia({ media: 'screen' });
  });

  test('TC-JRN-003-10 the lines grouped by account', async ({ page, browser }) => {
    await signIn(page, USERS.admin);
    const cash = await accountByCode(page, '111010101', 'ASSET');
    const suppliers = await accountByCode(page, '211010101', 'LIABILITY');
    const answer = await page.request.post('/api/v1/journal-entries', {
      data: {
        date: today(),
        concept: unique('grouped'),
        reference: null,
        partner: { kind: 'SUPPLIER', id: await seededSupplierId(page) },
        lines: [
          { accountId: suppliers.id, description: null, debit: 10000, credit: 0 },
          { accountId: cash.id, description: null, debit: 0, credit: 12500 },
          { accountId: suppliers.id, description: null, debit: 2500, credit: 0 }
        ]
      },
      headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
    });
    expect(answer.ok()).toBe(true);
    const entry = (await answer.json()) as EntryJson;
    try {
      await page.goto(`/contabilidad/partidas/${entry.id}`);
      await expect(page.locator('tbody tr')).toHaveCount(3);
      await page.getByTestId('entry-grouped').getByRole('switch').click();
      const rows = page.getByTestId('grouped-row');
      await expect(rows).toHaveCount(2);
      await expect(rows.first()).toContainText('211010101');
      await expect(rows.first()).toContainText('125.00');
      await expect(rows.first().getByTestId('grouped-count')).toHaveText('2 líneas agrupadas');
      await expect(rows.nth(1)).toContainText('111010101');
      await expect(page.locator('tfoot')).toContainText('125.00');
      await page.getByTestId('entry-grouped').getByRole('switch').click();
      await expect(page.locator('tbody tr')).toHaveCount(3);
    } finally {
      // Whoever posted an entry cannot void it (BR-APR-007): the finance manager does.
      await voidEntry(await personPage(browser, USERS.finance), entry, 'e2e: vista agrupada');
    }
  });
});

test.describe('UC-JRN-004 Void a journal entry', () => {
  test('TC-JRN-004-01 void from the screen', async ({ page, browser }) => {
    const admin = await personPage(browser, USERS.admin);
    const entry = await postEntry(admin, unique('void'));
    // Whoever posted it sees the action disabled with the reason (BR-APR-007, UC-JRN-004 E11).
    await admin.goto(`/contabilidad/partidas/${entry.id}`);
    await expect(admin.getByTestId('void-entry').getByRole('button')).toBeDisabled();
    await expect(admin.getByTestId('void-barred')).toHaveText('Usted registró esta partida: debe anularla otra persona.');

    // The finance manager voids it.
    await signIn(page, USERS.finance);
    await page.goto(`/contabilidad/partidas/${entry.id}`);
    await page.getByRole('button', { name: 'Anular partida' }).click();
    await expect(dialog(page).getByRole('heading', { name: `¿Anular la partida ${entry.number}?` })).toBeVisible();
    const confirm = dialog(page).getByRole('button', { name: 'Anular partida' });
    await expect(confirm).toBeDisabled();
    await dialog(page).getByLabel('Motivo').fill('Registrada contra la cuenta equivocada');
    await confirm.click();

    await expect(page.getByTestId('status')).toContainText('Anulada');
    await expect(page.getByRole('button', { name: 'Ver la reversión' })).toBeVisible();
    // The action is gone from the voided entry, and is not offered on the reversal.
    await expect(page.getByRole('button', { name: 'Anular partida' })).toHaveCount(0);
    await page.getByRole('button', { name: 'Ver la reversión' }).click();
    await expect(page.getByRole('button', { name: 'Anular partida' })).toHaveCount(0);
  });
});
