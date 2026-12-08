import { type Locator, type Page, expect, test } from '@playwright/test';
import { today } from './support/api';
import { BUDGET_ACCOUNTS, CURRENT_YEAR, approvedModification, setBudgetable } from './support/budgets';
import { amount, bands, share, tableView } from './support/charts';
import { menuIds, openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// Slice 18d: the budget against the books (UC-REP-016), the board's tile (UC-REP-005 `budget`) and the budget on the monthly card
// (UC-REP-007 `budget`, drawn on "Inicio ejecutivo", UC-REP-003). The e2e stack seeds no budget: the administrator marks the budget
// specs' accounts budgetable for the file and puts them back at its end, and each test makes the current year's version in force a
// modification of its original with lines on the income account and on the stationery expense (`approvedModification`). What stays:
// the current year's approved versions (BR-REP-015: never undone), as TC-COA-003-11 leaves one; no line on the account that spec
// expects without one (`BUDGET_ACCOUNTS.other`), and nothing in the works. The monthly card of "Inicio ejecutivo" then draws the
// budget for a holder of `budget.read`, which TC-REP-003-12 reads from the answer.

test.describe.configure({ mode: 'serial' });

test.beforeAll(async ({ browser }) => {
  await setBudgetable(browser, true);
});

test.afterAll(async ({ browser }) => {
  await setBudgetable(browser, false);
});

const LINES = [
  { account: BUDGET_ACCOUNTS.income, annual: 1_500_000 },
  { account: BUDGET_ACCOUNTS.expense, annual: 360_000 }
];

/** Integer cents as the report's cells write them: "1,234.56", "-1,234.56". */
const money = (cents: number): string => amount(cents).replace('Q ', '');
/** Integer cents as a key-value tile writes them: "Q 1,234.56", "Q -1,234.56". */
const quetzales = (cents: number): string => `Q ${money(cents)}`;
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

interface FigureJson {
  original: number | null;
  budget: number;
  actual: number;
  variation: number;
  variationBp: number | null;
  favourable: boolean | null;
}
interface ExecutionJson {
  year: number;
  version: { number: number } | null;
  original: { number: number } | null;
  sections: { key: string; rows: { account: { code: string } | null; range: FigureJson }[]; range: FigureJson }[];
  result: { range: FigureJson } | null;
}
interface MonthJson {
  month: string;
  to: string;
  netSales: number;
  result: number;
  budget: { netSales: number; result: number } | null;
}

async function json<T>(page: Page, path: string): Promise<T> {
  const answer = await page.request.get(path);
  if (!answer.ok()) throw new Error(`${path} answered ${answer.status()}`);
  return (await answer.json()) as T;
}

const judgement = (favourable: boolean | null): string => (favourable === null ? '' : favourable ? 'A favor' : 'En contra');

async function expectFigures(row: Locator, figure: FigureJson, withOriginal: boolean): Promise<void> {
  if (withOriginal) await expect(row.getByTestId('original').first()).toHaveText(figure.original === null ? '—' : money(figure.original));
  await expect(row.getByTestId('budget').first()).toHaveText(money(figure.budget));
  await expect(row.getByTestId('actual').first()).toHaveText(money(figure.actual));
  await expect(row.getByTestId('variation').first()).toHaveText(money(figure.variation));
  await expect(row.getByTestId('judgement').first()).toHaveText(judgement(figure.favourable));
}

test('TC-REP-016-01 the report on screen', async ({ page, browser }) => {
  const { inForce, original } = await approvedModification(browser, CURRENT_YEAR, LINES);
  const month = Number(today().slice(5, 7));

  await signIn(page, USERS.finance);
  expect(await menuIds(page)).toContain('budget-execution');
  await openMenuEntry(page, 'budget-execution');
  await expect(page.getByRole('heading', { name: `Presupuesto y ejecución ${CURRENT_YEAR}`, level: 1 })).toBeVisible();
  await expect(page.getByTestId('preliminary')).toHaveText('Preliminar');

  // The year and the months are the URL's: January to this month of the current year.
  await page.goto(`/reportes/presupuesto-y-ejecucion?anio=${CURRENT_YEAR}&de=1&a=${month}`);
  const answer = await json<ExecutionJson>(page, `/api/v1/reports/budget-execution?year=${CURRENT_YEAR}&fromMonth=1&toMonth=${month}`);
  expect(answer.version?.number).toBe(inForce);
  expect(answer.original?.number).toBe(original);
  await expect(page.getByTestId('version')).toContainText(`Versión ${inForce} en vigor`);
  await expect(page.getByTestId('version')).toContainText(`Original: versión ${original}`);

  // The sections with their accounts, "Original" beside "Presupuesto", each figure as the API answers it; "Sin presupuesto" last.
  const table = page.getByTestId('budget-execution');
  await expect(table.getByRole('columnheader', { name: 'Original' })).toBeVisible();
  for (const section of answer.sections) {
    const body = table.locator(`tbody[data-section="${section.key}"]`);
    await expect(body.getByTestId('row')).toHaveCount(section.rows.length);
    for (const row of section.rows) {
      await expectFigures(body.locator(`tr[data-testid="row"][data-account="${row.account?.code ?? 'unbudgeted'}"]`), row.range, true);
    }
    await expectFigures(body.getByTestId('section-total'), section.range, true);
    await expect(body.getByTestId('row').last()).toHaveAttribute('data-account', 'unbudgeted');
  }
  await expectFigures(table.getByTestId('result'), answer.result!.range, true);
  // "Sin presupuesto" in italics; the income account's line with its original (version 1's) beside the modification's.
  await expect(table.locator('tr[data-account="unbudgeted"] th').first()).toHaveCSS('font-style', 'italic');
  const income = table.locator(`tbody[data-section="NET_SALES"] tr[data-testid="row"][data-account="${BUDGET_ACCOUNTS.income.code}"]`);
  await expect(income).toContainText(BUDGET_ACCOUNTS.income.code);
  const expense = answer.sections
    .find((s) => s.key === 'OPERATING_EXPENSES')!
    .rows.find((r) => r.account?.code === BUDGET_ACCOUNTS.expense.code)!;
  // The expense is new in the modification: its original is 0 and its budget the months' share of 3 600.00.
  expect(expense.range.original).toBe(0);

  // A row opens its months, from the same answer.
  await income
    .getByTestId('toggle-months')
    .getByRole('button', { name: new RegExp(`^Ver los meses de ${BUDGET_ACCOUNTS.income.code} `) })
    .click();
  const months = table.locator('tbody[data-section="NET_SALES"] [data-testid="month-row"]');
  await expect(months).toHaveCount(month);
  await expect(months.first().locator('th')).toHaveText('Enero');
  await expect(months.last().locator('th')).toHaveText(MONTHS[month - 1]);
  await income
    .getByTestId('toggle-months')
    .getByRole('button', { name: new RegExp(`^Ocultar los meses de ${BUDGET_ACCOUNTS.income.code} `) })
    .click();
  await expect(months).toHaveCount(0);

  // The CSV of the same year and months.
  const download = page.waitForEvent('download');
  await page.getByTestId('csv').getByRole('button').click();
  expect((await download).suggestedFilename()).toBe(`presupuesto-y-ejecucion-${CURRENT_YEAR}-01-${String(month).padStart(2, '0')}.csv`);

  // Print: the company, the year and "PRELIMINAR" in the heading only paper shows; the filters are not on paper.
  await page.emulateMedia({ media: 'print' });
  const head = page.getByTestId('print-head');
  await expect(head).toContainText('Empresa Demo, S.A.');
  await expect(head).toContainText(`Presupuesto y ejecución ${CURRENT_YEAR}`);
  await expect(head).toContainText('PRELIMINAR');
  await expect(page.getByTestId('from')).toBeHidden();
  await page.emulateMedia({ media: 'screen' });

  // Without budget.read (the treasurer reads the books only) the entry is not offered and the address opens the no-access page.
  const treasurer = await (await browser.newContext()).newPage();
  try {
    await signIn(treasurer, USERS.treasury);
    expect(await menuIds(treasurer)).not.toContain('budget-execution');
    await treasurer.goto('/reportes/presupuesto-y-ejecucion');
    await expect(treasurer).toHaveURL(/\/sin-acceso/);
  } finally {
    await treasurer.context().close();
  }
});

test('TC-REP-005-08 the budget tile on the board', async ({ page, browser }) => {
  const { inForce } = await approvedModification(browser, CURRENT_YEAR, LINES);
  await signIn(page, USERS.finance);
  await page.goto(`/tableros/junta-directiva?anio=${CURRENT_YEAR}`);
  const board = await json<{ asOf: string; budget: Record<string, number | null> | null }>(
    page,
    `/api/v1/reports/board?year=${CURRENT_YEAR}`
  );
  const budget = board.budget!;
  expect(budget.versionNumber).toBe(inForce);

  // The tile: the annual amount, the execution, the actual, the budget and the variation to this month, judged, and the original.
  const tile = page.getByTestId('budget-tile');
  await expect(tile.getByRole('heading', { name: 'Presupuesto de ventas netas' })).toBeVisible();
  await expect(tile.getByTestId('budget-version')).toHaveText(`Versión ${inForce} en vigor`);
  const monthName = MONTHS[Number(board.asOf.slice(5, 7)) - 1].toLowerCase();
  const fact = (label: string) => tile.locator('.pair', { has: page.locator('dt', { hasText: new RegExp(`^${label}$`) }) }).locator('dd');
  await expect(fact('Presupuesto anual')).toContainText(quetzales(budget.annual!));
  await expect(fact('Ejecución')).toContainText(share(budget.executionBp));
  await expect(fact('Ventas netas reales')).toContainText(quetzales(budget.actual!));
  await expect(fact(`Presupuesto a ${monthName}`)).toContainText(quetzales(budget.toDate!));
  await expect(fact(`Variación a ${monthName}`)).toContainText(quetzales(budget.variation!));
  await expect(tile.getByTestId('budget-judgement')).toHaveText(budget.variation! >= 0 ? 'A favor' : 'En contra');
  await expect(fact('Original')).toContainText(quetzales(budget.original!));

  // Without budget.read the board has no tile (its `budget` is null, BR-REP-008).
  const treasurer = await (await browser.newContext()).newPage();
  try {
    await signIn(treasurer, USERS.treasury);
    await treasurer.goto(`/tableros/junta-directiva?anio=${CURRENT_YEAR}`);
    await expect(treasurer.getByTestId('kpi-results')).toBeVisible();
    await expect(treasurer.getByTestId('budget-tile')).toHaveCount(0);
  } finally {
    await treasurer.context().close();
  }
});

test('TC-REP-003-13 the budget on the monthly card', async ({ page, browser }) => {
  await approvedModification(browser, CURRENT_YEAR, LINES);
  await signIn(page, USERS.finance);
  await page.goto('/tableros/inicio-ejecutivo');
  const answer = await json<{ months: MonthJson[] }>(page, '/api/v1/reports/monthly-results');
  expect(answer.months.every((month) => month.budget !== null)).toBe(true);

  // The budget beside the actual: an outlined column of budgeted net sales and a dashed line of the budgeted result, both named.
  const card = page.getByTestId('monthly');
  await expect(card.locator('.legend')).toHaveText(/Ventas netas\s+Presupuesto ventas\s+Resultado\s+Presupuesto resultado/);
  await expect(card.locator('svg path.line[stroke-dasharray]')).toHaveCount(1);
  expect(await card.locator('svg path.outlined').count()).toBeGreaterThan(0);
  await expect(bands(card)).toHaveCount(answer.months.length);
  const last = answer.months.at(-1)!;
  await expect(bands(card).last()).toHaveAttribute('aria-label', new RegExp(`Presupuesto ventas ${escape(amount(last.budget!.netSales))}`));

  // "Ver tabla": the budget's columns beside the figures they plan.
  const table = await tableView(card);
  expect(table.rows.map((row) => row.slice(1))).toEqual(
    answer.months.map((month) => [
      amount(month.netSales),
      amount(month.budget!.netSales),
      amount(month.result),
      amount(month.budget!.result)
    ])
  );
  await expect(card.getByRole('columnheader')).toHaveText([
    'Mes',
    'Ventas netas',
    'Presupuesto ventas',
    'Resultado',
    'Presupuesto resultado'
  ]);

  // Without budget.read the card draws the actual alone (UC-REP-007's `budget` is null, BR-REP-008).
  const treasurer = await (await browser.newContext()).newPage();
  try {
    await signIn(treasurer, USERS.treasury);
    await treasurer.goto('/tableros/inicio-ejecutivo');
    await expect(treasurer.getByTestId('monthly').locator('.legend')).toHaveText(/^\s*Ventas netas\s+Resultado\s*$/);
  } finally {
    await treasurer.context().close();
  }
});

/** A text for a regular expression, its special characters escaped. */
function escape(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}
