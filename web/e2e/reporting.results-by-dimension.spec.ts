import { type Locator, type Page, expect, test } from '@playwright/test';
import { type EntryJson, accountByCode, headers, today, voidEntry } from './support/api';
import { branchId } from './support/purchase-orders';
import { money } from './support/sales';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

interface ResultJson {
  rows: { value: { code: string } | null; income: number; result: number; incomeShareBp: number | null }[];
  totals: { income: number; result: number };
}

const MONTHS = [
  'Enero',
  'Febrero',
  'Marzo',
  'Abril',
  'Mayo',
  'Junio',
  'Julio',
  'Agosto',
  'Septiembre',
  'Octubre',
  'Noviembre',
  'Diciembre'
];

/** Picks an option of a `bba-select` by its visible text and waits until its panel is gone (as fin.reports.spec.ts does). */
async function choose(page: Page, select: Locator, option: string): Promise<void> {
  await select.locator('mat-select').click();
  await page.getByRole('option', { name: option, exact: true }).click();
  await expect(page.getByRole('listbox')).toHaveCount(0);
}

/** "Otros Servicios prestados": an income account (family 41) that requires no dimension. */
const INCOME_ACCOUNT = '411020110';
const CASH_ACCOUNT = '111010101';

/** Posts a balanced entry as [page]'s user: each income line credited (with its branch, or none) against one cash debit. */
async function postIncome(page: Page, concept: string, lines: { branchId: string | null; cents: number }[]): Promise<EntryJson> {
  const income = await accountByCode(page, INCOME_ACCOUNT, 'INCOME');
  const cash = await accountByCode(page, CASH_ACCOUNT, 'ASSET');
  const total = lines.reduce((sum, line) => sum + line.cents, 0);
  const answer = await page.request.post('/api/v1/journal-entries', {
    data: {
      date: today(),
      concept,
      lines: [
        { accountId: cash.id, debit: total, credit: 0 },
        ...lines.map((line) => ({ accountId: income.id, debit: 0, credit: line.cents, branchId: line.branchId }))
      ]
    },
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() })
  });
  if (!answer.ok()) throw new Error(`posting an entry answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as EntryJson;
}

async function resultOf(page: Page, kind: string, from: string, to: string): Promise<ResultJson> {
  return (await (await page.request.get(`/api/v1/reports/results-by-dimension?kind=${kind}&from=${from}&to=${to}`)).json()) as ResultJson;
}

const incomeOf = (result: ResultJson, code: string | null): number => result.rows.find((row) => (row.value?.code ?? null) === code)!.income;

// Two entries the accountant posts today on an income account (UC-REP-002): one with a line on branch 0101 (region 01) and one on
// 0201 (region 02), and one with no branch at all ("Sin asignar"). The report is read through the API before and after, so the spec
// asserts what its own entries add, and compares the screen with the API's figures instead of fixed totals. Both entries are voided
// in `finally` by the finance manager (an entry's author cannot void it, BR-APR-007); an entry and its reversal net to zero.

test.describe('UC-REP-002 Result by dimension for a range of months', () => {
  test('TC-REP-002-01 result by region on screen', async ({ page, browser }) => {
    await signIn(page, USERS.contador);
    const finance = await personPage(browser, USERS.finance);
    const entries: EntryJson[] = [];
    const [year, month] = today().split('-').map(Number);
    const from = `${year}-01`;
    const to = `${year}-${String(month).padStart(2, '0')}`;
    try {
      const before = await resultOf(page, 'regions', from, to);
      const stamp = Date.now();
      entries.push(
        await postIncome(page, `e2e resultado por región ${stamp}`, [
          { branchId: await branchId(page, '0101'), cents: 30_000 },
          { branchId: await branchId(page, '0201'), cents: 15_000 }
        ])
      );
      entries.push(await postIncome(page, `e2e resultado sin sucursal ${stamp}`, [{ branchId: null, cents: 5_000 }]));
      const regions = await resultOf(page, 'regions', from, to);
      expect(incomeOf(regions, '01') - incomeOf(before, '01')).toBe(30_000);
      expect(incomeOf(regions, '02') - incomeOf(before, '02')).toBe(15_000);
      expect(incomeOf(regions, null) - incomeOf(before, null)).toBe(5_000);
      expect(regions.rows.at(-1)!.value).toBeNull();

      await page.locator('[data-menu="result-by-region"]').click();
      await expect(page.getByRole('heading', { name: 'Resultado por región', level: 1 })).toBeVisible();
      await expect(page).toHaveURL(/tipo=regions/);
      await expect(page.locator('[data-menu="result-by-region"]')).toHaveAttribute('aria-current', 'page');
      await expect(page.getByTestId('preliminary')).toHaveText('Preliminar');
      const table = page.getByTestId('results-by-dimension');
      for (const code of ['01', '02']) {
        const row = table.locator(`tr[data-code="${code}"]`);
        await expect(row.getByTestId('row-income')).toHaveText(money(incomeOf(regions, code)));
        await expect(row.getByTestId('row-result')).toHaveText(money(regions.rows.find((item) => item.value?.code === code)!.result));
      }
      const unassigned = table.locator('tr[data-code="unassigned"]');
      await expect(unassigned).toContainText('Sin asignar');
      await expect(unassigned.getByTestId('row-income')).toHaveText(money(incomeOf(regions, null)));
      // "Sin asignar" is the last row; the footer is the grand total, its share 100.0 % while there is income.
      await expect(table.locator('tbody tr').last()).toHaveAttribute('data-code', 'unassigned');
      const totals = page.getByTestId('totals');
      await expect(totals).toContainText('GRAN TOTAL');
      await expect(totals.getByTestId('total-income')).toHaveText(money(regions.totals.income));
      await expect(totals.getByTestId('total-result')).toHaveText(money(regions.totals.result));
      await expect(totals.getByTestId('total-share')).toHaveText('100.0 %');

      // Another kind: the business lines' rows (the entries carry none, so their income is in "Sin asignar").
      await choose(page, page.getByTestId('kind'), 'Líneas de negocio');
      await expect(page).toHaveURL(/tipo=business-lines/);
      await expect(page.getByRole('heading', { name: 'Resultado por línea de negocio', level: 1 })).toBeVisible();
      await expect(page.locator('[data-menu="result-by-business-line"]')).toHaveAttribute('aria-current', 'page');
      const lines = await resultOf(page, 'business-lines', from, to);
      for (const row of lines.rows) {
        const code = row.value?.code ?? 'unassigned';
        await expect(table.locator(`tr[data-code="${code}"]`).getByTestId('row-income')).toHaveText(money(row.income));
      }
      await expect(table.locator('tbody tr')).toHaveCount(lines.rows.length);
      await expect(table.locator('tr[data-code="05"]')).toContainText('Abarrotes');

      // The range is kept in the URL too: the current month only (in January, which already starts the range, January to February).
      const rangeText = month > 1 ? `${MONTHS[month - 1]} de ${year}` : `Enero a febrero de ${year}`;
      if (month > 1) await choose(page, page.getByTestId('from'), MONTHS[month - 1]);
      else await choose(page, page.getByTestId('to'), 'Febrero');
      await expect(page).toHaveURL(month > 1 ? new RegExp(`de=${month}`) : /a=2/);
      await expect(page).toHaveURL(/tipo=business-lines/);

      // The CSV is the same kind and range, as a file (UC-REP-002 A2).
      const chosenFrom = month > 1 ? to : `${year}-01`;
      const chosenTo = month > 1 ? to : `${year}-02`;
      await expect(table).toBeVisible();
      const download = page.waitForEvent('download');
      await page.getByTestId('csv').getByRole('button').click();
      expect((await download).suggestedFilename()).toBe(`resultado-por-lineas-de-negocio-${chosenFrom}-${chosenTo}.csv`);

      // Print: the company and the range chosen in the heading; the filters and actions are not on paper.
      await page.emulateMedia({ media: 'print' });
      const head = page.getByTestId('print-head');
      await expect(head).toContainText('Empresa Demo, S.A.');
      await expect(head).toContainText('Resultado por línea de negocio');
      await expect(head).toContainText(rangeText);
      await expect(page.getByTestId('kind')).toBeHidden();
      await page.emulateMedia({ media: 'screen' });
    } finally {
      for (const entry of entries) await voidEntry(finance, entry, 'Limpieza de la prueba e2e');
    }
  });
});
