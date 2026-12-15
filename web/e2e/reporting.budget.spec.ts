import { type Page, expect, test } from '@playwright/test';
import {
  BUDGET_ACCOUNTS,
  CURRENT_YEAR,
  NEXT_YEAR,
  approveAsFinance,
  freeYear,
  prepareVersion,
  setBudgetable,
  versionsOf
} from './support/budgets';
import { accountByCode, headers } from './support/api';
import { menuIds } from './support/menu';
import { confirmDialog, pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';

// Slice 18c: UC-REP-010..015, UC-REP-023, UC-REP-024 and the account card's budget (UC-COA-003 A1). The seeded chart has no budgetable
// account, so the administrator marks three for the file and puts them back at its end. The specs work the next fiscal year, which
// nothing else reads; every draft or version in approval a spec leaves is rejected and discarded in `finally` (`freeYear`). An
// approved version is never undone (BR-REP-015): TC-REP-015-01 leaves the next year's approved and runs after the two that create a
// first version, and TC-COA-003-11 leaves the current year's. No other spec reads a budget.

test.describe.configure({ mode: 'serial' });

test.beforeAll(async ({ browser }) => {
  await setBudgetable(browser, true);
});

test.afterAll(async ({ browser }) => {
  await setBudgetable(browser, false);
});

/** Opens "Presupuestos" of [year] and starts its next version from the screen: the first one, or a modification with a reason. */
async function startVersion(page: Page, year: number): Promise<void> {
  await page.goto(`/reportes/presupuestos?anio=${year}`);
  await expect(page.getByRole('heading', { name: 'Presupuestos', level: 1 })).toBeVisible();
  const modify = page.getByTestId('modify-budget');
  if (await modify.isVisible()) {
    await modify.click();
    await confirmDialog(page, 'Modificar presupuesto', 'e2e: modificación del presupuesto');
  } else {
    await page.getByTestId('new-budget').click();
  }
  await expect(page.getByRole('heading', { name: new RegExp(`Presupuesto ${year} · versión \\d+`), level: 1 })).toBeVisible();
  await expect(page.getByTestId('budget-status')).toHaveText('Borrador');
}

/** Opens the card of an account of [BUDGET_ACCOUNTS] from its direct link (UC-COA-003), as `coa.chart.spec.ts` does. */
async function openAccount(page: Page, account: { code: string; family: string }): Promise<void> {
  const { id } = await accountByCode(page, account.code, account.family);
  await page.goto(`/contabilidad/plan-de-cuentas?cuenta=${id}`);
  await expect(page.getByTestId('account-card')).toContainText(account.code);
}

const line = (page: Page, code: string) => page.locator(`[data-testid="budget-line"][data-account="${code}"]`);

/** Adds [code] with [annual] (text in Q) through "Agregar cuenta". */
async function addLine(page: Page, code: string, annual: string): Promise<void> {
  await pick(page, page, 'Agregar cuenta', code);
  await page.getByTestId('add-line').click();
  await line(page, code).getByTestId('line-annual').getByRole('textbox').fill(annual);
}

test('TC-REP-012-01 prepare and submit on screen', async ({ page, browser }) => {
  await freeYear(browser, NEXT_YEAR);
  try {
    await signIn(page, USERS.contador);
    // The entry is the first of Presupuestos (ADR-0028; V231 had none of its own).
    expect(await menuIds(page)).toContain('budgets');
    await startVersion(page, NEXT_YEAR);

    await addLine(page, BUDGET_ACCOUNTS.income.code, '12000.05');
    await line(page, BUDGET_ACCOUNTS.income.code).getByTestId('spread-line').click();
    // Twelve equal parts, December the rest (BR-REP-014): 1,000.00 eleven times and 1,000.05 in December.
    await expect(line(page, BUDGET_ACCOUNTS.income.code).getByTestId('line-month-1').getByRole('textbox')).toHaveValue('1,000.00');
    await expect(line(page, BUDGET_ACCOUNTS.income.code).getByTestId('line-month-12').getByRole('textbox')).toHaveValue('1,000.05');
    await addLine(page, BUDGET_ACCOUNTS.expense.code, '2400');
    await line(page, BUDGET_ACCOUNTS.expense.code).getByTestId('spread-line').click();

    const saved = page.waitForResponse((response) => /\/api\/v1\/budget-versions\/[^/]+\/lines$/.test(response.url()));
    await page.getByTestId('save-budget').click();
    expect((await saved).status()).toBe(200);
    await expect(page.getByText('Se guardó el presupuesto.')).toBeVisible();
    // Saved and read back: each line in its section, the months as stored.
    await expect(page.getByTestId('budget-line')).toHaveCount(2);
    await expect(page.locator('[data-testid="section-total"][data-section="NET_SALES"]')).toContainText('12,000.05');
    await expect(page.locator('[data-testid="section-total"][data-section="OPERATING_EXPENSES"]')).toContainText('2,400.00');

    await page.getByTestId('submit-budget').click();
    await confirmDialog(page, 'Enviar a aprobación');
    await expect(page.getByTestId('budget-status')).toHaveText('En aprobación');
    await expect(page.getByTestId('budget-rounds')).toContainText('Ronda 1');
    // The lines are fixed while it waits (UC-REP-013 E3): no grid to edit.
    await expect(page.getByTestId('save-budget')).toHaveCount(0);
    await expect(line(page, BUDGET_ACCOUNTS.income.code).getByTestId('line-annual')).toHaveText('12,000.05');
  } finally {
    await freeYear(browser, NEXT_YEAR);
  }
});

test('TC-REP-013-01 the months sum refused on screen', async ({ page, browser }) => {
  await freeYear(browser, NEXT_YEAR);
  try {
    await signIn(page, USERS.contador);
    await startVersion(page, NEXT_YEAR);
    await addLine(page, BUDGET_ACCOUNTS.income.code, '1200');
    await line(page, BUDGET_ACCOUNTS.income.code).getByTestId('spread-line').click();
    // One month off: the twelve add up to 1,250.00 against an annual 1,200.00.
    await line(page, BUDGET_ACCOUNTS.income.code).getByTestId('line-month-3').getByRole('textbox').fill('150');

    let sent = false;
    page.on('request', (request) => {
      if (request.method() === 'PUT' && request.url().endsWith('/lines')) sent = true;
    });
    await page.getByTestId('save-budget').click();
    const marked = page.locator('[data-testid="budget-line"][data-marked="true"]');
    await expect(marked).toHaveCount(1);
    await expect(marked.getByTestId('line-problem')).toContainText('Los meses suman Q 1,250.00 y el monto anual es Q 1,200.00');
    await expect(page.getByTestId('form-error')).toContainText('Hay 1 línea marcada');
    expect(sent).toBe(false);
    // Nothing was saved: the draft has no line.
    const draft = (await versionsOf(page, NEXT_YEAR)).items.find((item) => item.status === 'BORRADOR');
    expect(draft).toBeTruthy();
    const stored = await page.request.get(`/api/v1/budget-versions/${draft!.id}`);
    expect(((await stored.json()) as { lines: unknown[] }).lines).toHaveLength(0);
  } finally {
    await freeYear(browser, NEXT_YEAR);
  }
});

test('TC-REP-015-01 approve as another user on screen', async ({ page, browser }) => {
  await freeYear(browser, NEXT_YEAR);
  // The administrator holds both budget.prepare and budget.approve: it prepares and submits, so it sees the decision barred
  // (BR-APR-002); the accountant holds no budget.approve and would not see the buttons at all (UC-REP-011 step 4).
  const admin = await (await browser.newContext()).newPage();
  try {
    await signIn(admin, USERS.admin);
    const version = await prepareVersion(admin, NEXT_YEAR, 360_000, true);
    await admin.goto(`/reportes/presupuestos/${version.id}`);
    await expect(admin.getByTestId('budget-status')).toHaveText('En aprobación');
    await expect(admin.getByTestId('approve-budget').getByRole('button')).toBeDisabled();
    await expect(admin.getByTestId('reject-budget').getByRole('button')).toBeDisabled();
    await expect(admin.getByTestId('decision-barred')).toContainText('Usted envió esta versión');

    // The finance manager finds it in "Por atender" and approves it.
    await signIn(page, USERS.finance);
    await page.goto('/por-atender');
    await page.getByRole('link', { name: /Presupuestos por aprobar/ }).click();
    await expect(page).toHaveURL(/\/reportes\/presupuestos\?estado=EN_APROBACION/);
    const row = page.locator(`[data-testid="budget-version"][data-number="${version.number}"]`);
    await expect(row).toHaveAttribute('data-status', 'EN_APROBACION');
    await row.getByRole('link').click();
    await page.getByTestId('approve-budget').click();
    await confirmDialog(page, 'Aprobar');
    await expect(page.getByTestId('budget-status')).toHaveText('Aprobada');
    await expect(page.getByTestId('budget-rounds')).toContainText('Aprobada el');

    await page.goto(`/reportes/presupuestos?anio=${NEXT_YEAR}`);
    await expect(page.getByTestId('in-force')).toHaveText(`Versión ${version.number}`);
  } finally {
    await admin.context().close();
    await freeYear(browser, NEXT_YEAR);
  }
});

test('TC-COA-003-11 the annual budget on the card', async ({ page, browser }) => {
  await freeYear(browser, CURRENT_YEAR);
  // The current year's budget in force carries the income account; a first version is made and approved when there is none.
  const list = await (async () => {
    const accountant = await (await browser.newContext()).newPage();
    try {
      await signIn(accountant, USERS.contador);
      if (!(await versionsOf(accountant, CURRENT_YEAR)).inForce) {
        await approveAsFinance(browser, await prepareVersion(accountant, CURRENT_YEAR, 600_000, true));
      }
      return await versionsOf(accountant, CURRENT_YEAR);
    } finally {
      await accountant.context().close();
    }
  })();
  const inForce = list.inForce!;

  await signIn(page, USERS.contador);
  const card = page.getByTestId('account-card');
  await openAccount(page, BUDGET_ACCOUNTS.income);
  await expect(card.getByTestId('account-budget')).toContainText(`Presupuesto anual ${CURRENT_YEAR}`);
  await expect(card.getByTestId('budget-amount')).toContainText(`(versión ${inForce.number})`);
  // Read only: nothing on the card edits the amount.
  await expect(card.getByTestId('account-budget').getByRole('textbox')).toHaveCount(0);

  await openAccount(page, BUDGET_ACCOUNTS.other);
  await expect(card.getByTestId('budget-none')).toHaveText(`Sin presupuesto para esta cuenta en la versión ${inForce.number}`);

  await openAccount(page, BUDGET_ACCOUNTS.income);
  await card.getByTestId('open-budget').click();
  await expect(page).toHaveURL(new RegExp(`/reportes/presupuestos/${inForce.id}$`));

  // A user without budget.read sees no budget on the card.
  const reader = await (await browser.newContext()).newPage();
  try {
    await signIn(reader, USERS.treasury);
    await openAccount(reader, BUDGET_ACCOUNTS.income);
    await expect(reader.getByTestId('account-card')).toContainText(BUDGET_ACCOUNTS.income.code);
    await expect(reader.getByTestId('account-budget')).toHaveCount(0);
  } finally {
    await reader.context().close();
    await freeYear(browser, CURRENT_YEAR);
  }
});

// UC-REP-029, UC-REP-030 (V270 T-BUD B1): the year's warning threshold. The history is append-only (BR-REP-029), so the specs work a year
// five ahead, nothing else reads it, and the second sets 80 again at its end.
const THRESHOLD_YEAR = CURRENT_YEAR + 4;
const CONTROL = `/reportes/control-presupuestario?anio=${THRESHOLD_YEAR}`;

interface YearJson {
  threshold: { percent: number; default: boolean };
  history: { percent: number }[];
}

async function yearOf(page: Page): Promise<YearJson> {
  return (await (await page.request.get(`/api/v1/budget-years/${THRESHOLD_YEAR}`)).json()) as YearJson;
}

test('TC-REP-029-03 the threshold on screen', async ({ page, browser }) => {
  await signIn(page, USERS.finance);
  expect(await menuIds(page)).toContain('budget-control');
  await page.goto(CONTROL);
  await expect(page.getByRole('heading', { name: 'Control presupuestario', level: 1 })).toBeVisible();
  const stored = await yearOf(page);
  await expect(page.getByTestId('threshold')).toContainText(`alerta desde el ${stored.threshold.percent} %`);
  await expect(page.getByTestId('threshold-change')).toHaveCount(stored.history.length);
  await expect(page.getByTestId('threshold-input')).toBeVisible();

  const reader = await (await browser.newContext()).newPage();
  try {
    await signIn(reader, USERS.contador);
    await reader.goto(CONTROL);
    await expect(reader.getByTestId('threshold')).toContainText(`alerta desde el ${stored.threshold.percent} %`);
    await expect(reader.getByTestId('threshold-input')).toHaveCount(0);
  } finally {
    await reader.context().close();
  }
});

test('TC-REP-030-05 set the threshold on screen', async ({ page }) => {
  await signIn(page, USERS.finance);
  await page.goto(CONTROL);
  const before = (await yearOf(page)).threshold.percent;
  const target = before === 85 ? 86 : 85;
  try {
    await page.getByTestId('threshold-input').getByRole('textbox').fill(String(target));
    await page.getByTestId('threshold-save').click();
    await expect(page.getByText(`Se guardó el umbral del ${THRESHOLD_YEAR}: ${target} %.`)).toBeVisible();
    await expect(page.getByTestId('threshold')).toContainText(`alerta desde el ${target} %`);
    await expect(page.getByTestId('threshold-change').first()).toContainText(`${target} %`);
    // A value outside 1 to 100 is refused on screen: nothing is sent.
    await page.getByTestId('threshold-input').getByRole('textbox').fill('101');
    await expect(page.getByTestId('threshold-save').getByRole('button')).toBeDisabled();
  } finally {
    if ((await yearOf(page)).threshold.percent !== 80) {
      await page.request.put(`/api/v1/budget-years/${THRESHOLD_YEAR}/threshold`, {
        data: { percent: 80 },
        headers: await headers(page)
      });
    }
  }
});
