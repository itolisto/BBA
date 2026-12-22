import { type Browser, type Locator, type Page, expect, test } from '@playwright/test';
import { type EntryJson, today, voidEntry } from './support/api';
import { BUDGET_ACCOUNTS, CURRENT_YEAR, approvedModification, setBudgetable } from './support/budgets';
import { amount, bands, share, tableView } from './support/charts';
import { postIncome } from './support/income';
import { menuIds, openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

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
  authorized: number;
  actual: number;
  committed: number;
  available: number;
  usedBp: number | null;
  state: string | null;
}
interface ExecutionJson {
  year: number;
  view: string;
  version: { number: number } | null;
  original: { number: number } | null;
  thresholdPercent: number;
  metrics: FigureJson & { states: Record<string, number> };
  groups: { key: string; cellCount: number; original: number | null; figures: FigureJson }[];
  rows: { month: number | null; account: { code: string }; costCenter: unknown; businessLine: unknown; figures: FigureJson }[];
  result: { authorized: number; actual: number } | null;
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

const STATE_LABEL: Record<string, string> = {
  SIN_PRESUPUESTO: 'Sin presupuesto',
  SOBREGIRADO: 'Sobregirado',
  SIN_ASIGNACION: 'Sin asignación',
  AGOTADO: 'Agotado',
  ALERTA: 'Alerta',
  DISPONIBLE: 'Disponible'
};

async function expectFigures(row: Locator, figure: FigureJson): Promise<void> {
  await expect(row.getByTestId('authorized').first()).toHaveText(money(figure.authorized));
  await expect(row.getByTestId('actual').first()).toHaveText(money(figure.actual));
  await expect(row.getByTestId('committed').first()).toHaveText(money(figure.committed));
  await expect(row.getByTestId('available').first()).toHaveText(money(figure.available));
  await expect(row.getByTestId('state-cell').first()).toHaveText(figure.state ? STATE_LABEL[figure.state] : '');
}

test('TC-REP-016-01 the report on screen', async ({ page, browser }) => {
  const { inForce, original } = await approvedModification(browser, CURRENT_YEAR, LINES);
  const month = Number(today().slice(5, 7));
  const query = `year=${CURRENT_YEAR}&fromMonth=1&toMonth=${month}`;

  await signIn(page, USERS.finance);
  expect(await menuIds(page)).toContain('budget-execution');
  await openMenuEntry(page, 'budget-execution');
  await expect(page.getByRole('heading', { name: 'Ejecución y alertas', level: 1 })).toBeVisible();
  await expect(page.getByTestId('preliminary')).toHaveText('Preliminar');

  // The year, the months and the tab are the URL's; the 18d address still opens the report.
  await page.goto(`/reportes/presupuesto-y-ejecucion?anio=${CURRENT_YEAR}&de=1&a=${month}`);
  await expect(page).toHaveURL(/\/reportes\/ejecucion-y-alertas\?/);
  const groups = await json<ExecutionJson>(page, `/api/v1/reports/budget-execution?${query}&view=GROUPS`);
  expect(groups.version?.number).toBe(inForce);
  expect(groups.original?.number).toBe(original);
  await expect(page.getByTestId('version')).toContainText(`Versión ${inForce} en vigor`);
  await expect(page.getByTestId('version')).toContainText(`Original: versión ${original}`);
  await expect(page.getByTestId('version')).toContainText(`Alerta desde el ${groups.thresholdPercent} % de uso`);

  // The metrics strip adds up the debit side and counts the cells by state.
  await expect(page.getByTestId('metric-authorized')).toContainText(money(groups.metrics.authorized));
  await expect(page.getByTestId('metric-actual')).toContainText(money(groups.metrics.actual));
  await expect(page.getByTestId('metric-available')).toContainText(money(groups.metrics.available));
  for (const [state, count] of Object.entries(groups.metrics.states)) {
    await expect(page.getByTestId('states').locator(`[data-state="${state}"]`)).toHaveText(`${STATE_LABEL[state]} · ${count}`);
  }

  // The groups, each figure as the API answers it, "Original" beside "Autorizado"; the result of the income statement's groups.
  const table = page.getByTestId('budget-groups');
  await expect(table.getByRole('columnheader', { name: 'Original' })).toBeVisible();
  await expect(table.getByTestId('group')).toHaveCount(groups.groups.length);
  for (const group of groups.groups) {
    await expectFigures(table.locator(`tr[data-group="${group.key}"]`), group.figures);
  }
  await expect(table.getByTestId('result').getByTestId('actual')).toHaveText(money(groups.result!.actual));

  // The CSV of the same year, months and view.
  const download = page.waitForEvent('download');
  await page.getByTestId('csv').getByRole('button').click();
  expect((await download).suggestedFilename()).toBe(`ejecucion-y-alertas-${CURRENT_YEAR}-groups-01-${String(month).padStart(2, '0')}.csv`);

  // The cells: the income account's line and the expense line, with their centre and line "Sin asignar"; a row filters by account.
  await page.getByTestId('tab-celdas').click();
  await expect(page).toHaveURL(/vista=celdas/);
  const cells = await json<ExecutionJson>(page, `/api/v1/reports/budget-execution?${query}&view=CELLS`);
  const cellTable = page.getByTestId('budget-cells');
  await expect(cellTable.getByTestId('cell')).toHaveCount(cells.rows.length);
  const income = cellTable.locator(`tr[data-testid="cell"][data-account="${BUDGET_ACCOUNTS.income.code}"]`);
  await expect(income).toContainText(BUDGET_ACCOUNTS.income.code);
  await expect(income).toContainText('Sin asignar');
  const row = cells.rows.find((r) => r.account.code === BUDGET_ACCOUNTS.income.code)!;
  await expectFigures(income, row.figures);
  await income.getByTestId('filter-by-account').click();
  await expect(page).toHaveURL(/cuenta=/);
  await expect(page.getByTestId('filter-account')).toContainText(BUDGET_ACCOUNTS.income.code);
  await expect(cellTable.getByTestId('cell')).toHaveCount(1);
  await page.getByTestId('clear-account').getByRole('button').click();
  await expect(cellTable.getByTestId('cell')).toHaveCount(cells.rows.length);

  // The alerts by month, and the year before beside the year.
  await page.getByTestId('tab-alertas').click();
  await expect(page).toHaveURL(/vista=alertas/);
  const alerts = await json<ExecutionJson>(page, `/api/v1/reports/budget-execution?${query}&view=ALERTS`);
  if (alerts.rows.length === 0) {
    await expect(page.getByTestId('empty')).toBeVisible();
  } else {
    await expect(page.getByTestId('alert')).toHaveCount(alerts.rows.length);
  }
  await page.getByTestId('tab-anterior').click();
  await expect(page).toHaveURL(/vista=anterior/);
  await expect(page.getByTestId('budget-history').getByRole('columnheader', { name: `Real ${CURRENT_YEAR - 1}` })).toBeVisible();

  // A group in the address narrows every tab; "Sin asignar" is a value of the centre filter.
  await page.goto(`/reportes/ejecucion-y-alertas?anio=${CURRENT_YEAR}&de=1&a=${month}&grupo=NET_SALES`);
  await expect(page.getByTestId('budget-groups').getByTestId('group')).toHaveCount(1);
  await expect(page.getByTestId('result')).toHaveCount(0);
  await page.goto(`/reportes/ejecucion-y-alertas?anio=${CURRENT_YEAR}&de=1&a=${month}&vista=celdas&centro=none`);
  const unassigned = await json<ExecutionJson>(page, `/api/v1/reports/budget-execution?${query}&view=CELLS&costCenterId=none`);
  await expect(page.getByTestId('budget-cells').getByTestId('cell')).toHaveCount(unassigned.rows.length);

  // Print: the company, the year and "PRELIMINAR" in the heading only paper shows; the filters are not on paper.
  await page.emulateMedia({ media: 'print' });
  const head = page.getByTestId('print-head');
  await expect(head).toContainText('Empresa Demo, S.A.');
  await expect(head).toContainText('Ejecución y alertas');
  await expect(head).toContainText('PRELIMINAR');
  await expect(page.getByTestId('from')).toBeHidden();
  // The tab bar is a control, and a long table is not clipped to its screen box (its sticky header is plain on paper).
  await expect(page.getByTestId('tab-celdas')).toBeHidden();
  const wrap = page.getByTestId('budget-cells').locator('.table-wrap');
  await expect(wrap).toHaveCSS('max-height', 'none');
  await expect(wrap).toHaveCSS('overflow-y', 'visible');
  await page.emulateMedia({ media: 'screen' });

  // Without budget.read (the treasurer reads the books only) the entry is not offered and the address opens the no-access page.
  const treasurer = await (await browser.newContext()).newPage();
  try {
    await signIn(treasurer, USERS.treasury);
    expect(await menuIds(treasurer)).not.toContain('budget-execution');
    await treasurer.goto('/reportes/ejecucion-y-alertas');
    await expect(treasurer).toHaveURL(/\/sin-acceso/);
  } finally {
    await treasurer.context().close();
  }
});

test('TC-REP-005-08 the budget tile on the board', async ({ page, browser }) => {
  const { inForce } = await approvedModification(browser, CURRENT_YEAR, LINES);
  await signIn(page, USERS.finance);
  await page.goto(`/tableros/junta-directiva?anio=${CURRENT_YEAR}`);
  const board = await json<{ to: string; budget: Record<string, number | null> | null }>(
    page,
    `/api/v1/reports/board?year=${CURRENT_YEAR}`
  );
  const budget = board.budget!;
  expect(budget.versionNumber).toBe(inForce);

  // The tile: the annual amount, the execution, the actual, the budget and the variation to this month, judged, and the original.
  const tile = page.getByTestId('budget-tile');
  await expect(tile.getByRole('heading', { name: 'Presupuesto de ventas netas' })).toBeVisible();
  await expect(tile.getByTestId('budget-version')).toHaveText(`Versión ${inForce} en vigor`);
  const monthName = MONTHS[Number(board.to.slice(5, 7)) - 1].toLowerCase();
  const fact = (label: string) =>
    tile.locator('.pair', { has: page.locator('dt', { hasText: new RegExp(`^\\s*${label}\\s*$`) }) }).locator('dd');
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
    await expect(treasurer.getByTestId('board-tiles')).toBeVisible();
    await expect(treasurer.getByTestId('budget-tile')).toHaveCount(0);
  } finally {
    await treasurer.context().close();
  }
});

// One income entry today gives the year an actual of its own, so that the card draws on a fresh stack (an empty year shows its empty
// state); the finance manager voids it in `finally` (an entry's author cannot, BR-APR-007).
test('TC-REP-003-13 the budget on the monthly card', async ({ page, browser }) => {
  await approvedModification(browser, CURRENT_YEAR, LINES);
  const accountant = await personPage(browser, USERS.contador);
  const finance = await personPage(browser, USERS.finance);
  const entries: EntryJson[] = [];
  try {
    entries.push(await postIncome(accountant, `e2e presupuesto mensual ${Date.now()}`, [{ branchId: null, cents: 30_000 }]));
    await monthlyCard(page, browser);
  } finally {
    for (const entry of entries) await voidEntry(finance, entry, 'Limpieza de la prueba e2e');
  }
});

async function monthlyCard(page: Page, browser: Browser): Promise<void> {
  await signIn(page, USERS.finance);
  await page.goto('/tableros/inicio-ejecutivo');
  const answer = await json<{ months: MonthJson[] }>(page, '/api/v1/reports/monthly-results');
  expect(answer.months.every((month) => month.budget !== null)).toBe(true);

  // The budget beside the actual: an outlined column of budgeted net sales and a dashed line of the budgeted result, both named.
  const card = page.getByTestId('monthly');
  await expect(card.locator('.legend')).toHaveText(
    /Ventas netas\s+Presupuesto ventas\s+Resultado antes de ISR\s+Presupuesto resultado antes de ISR/
  );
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
    'Resultado antes de ISR',
    'Presupuesto resultado antes de ISR'
  ]);

  // Without budget.read the card draws the actual alone (UC-REP-007's `budget` is null, BR-REP-008).
  const treasurer = await (await browser.newContext()).newPage();
  try {
    await signIn(treasurer, USERS.treasury);
    await treasurer.goto('/tableros/inicio-ejecutivo');
    await expect(treasurer.getByTestId('monthly').locator('.legend')).toHaveText(/^\s*Ventas netas\s+Resultado antes de ISR\s*$/);
  } finally {
    await treasurer.context().close();
  }
}

/** A text for a regular expression, its special characters escaped. */
function escape(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}
