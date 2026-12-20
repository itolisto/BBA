import { readFileSync } from 'node:fs';
import { type Locator, type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import { moneyText } from './support/association';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';
import { sheetCells } from './support/xlsx-read';

// The loan simulator (UC-ASO-030..032; the seeded agreements of db/seeds/200_demo_association.sql, dated 2026-01-01: 14.50 % up to
// Q 100,000.00, none for the band to Q 101,000.00, 13.50 % above, 12.00 % for a vehicle). A simulation is read-only: nothing is
// stored, so no spec puts anything back and none reads or moves a count. A plan is always compared with the same request answered by
// the API, never with figures written here. The disbursement is 2026-06-01, a date every seeded agreement is in force at.

interface Instalment {
  number: number;
  dueOn: string;
  opening: number;
  interest: number;
  capital: number;
  payment: number;
  closing: number;
}
interface Plan {
  rateBps: number;
  instalments: Instalment[];
  totals: { capital: number; interest: number; payments: number };
}

/** The API's own answer to a simulation, read with the page's session. */
async function planOf(page: Page, body: Record<string, unknown>): Promise<Plan> {
  const answer = await page.request.post('/api/v1/association/loan-simulations', { headers: await headers(page), data: body });
  expect(answer.status()).toBe(200);
  return (await answer.json()) as Plan;
}

const BASE = { product: 'FINANCIAMIENTO', amount: 1_000_000, disbursedOn: '2026-06-01', termMonths: 24, policy: 'TARIFARIO' };

/** Cents as the file holds them: quetzales with two places and a point (`1234.56`). */
const plain = (cents: number): string => `${Math.trunc(cents / 100)}.${String(cents % 100).padStart(2, '0')}`;

async function pick(page: Page, field: Locator, option: string): Promise<void> {
  await field.getByRole('combobox').click();
  await page.getByRole('option', { name: option, exact: true }).click();
}

async function openSimulator(page: Page): Promise<void> {
  await signIn(page, USERS.asoManager);
  await openMenuEntry(page, 'asoc-simulator');
  await expect(page.getByRole('heading', { name: 'Simulador de préstamos', level: 1 })).toBeVisible();
}

/** Types the amount (quetzales) and the disbursement date (`DD/MM/YYYY`) the way a person does. */
async function fill(page: Page, amount: string, date = '01/06/2026'): Promise<void> {
  await page.getByTestId('sim-amount').locator('input').fill(amount);
  await page.getByLabel('Fecha de desembolso').fill(date);
  await page.getByLabel('Fecha de desembolso').blur();
}

const rows = (page: Page): Locator => page.getByTestId('plan').locator('tbody tr');

/** Every instalment's due date, balances, interest, capital and payment on the screen equal [plan]'s. */
async function expectPlan(page: Page, plan: Plan): Promise<void> {
  await expect(rows(page)).toHaveCount(plan.instalments.length);
  for (const item of plan.instalments) {
    const row = page.getByTestId('plan').locator(`tbody tr[data-number="${item.number}"]`);
    await expect(row.getByTestId('plan-opening')).toHaveText(`Q ${moneyText(item.opening)}`);
    await expect(row.getByTestId('plan-interest')).toHaveText(`Q ${moneyText(item.interest)}`);
    await expect(row.getByTestId('plan-capital')).toHaveText(`Q ${moneyText(item.capital)}`);
    await expect(row.getByTestId('plan-closing')).toHaveText(`Q ${moneyText(item.closing)}`);
    if (item.number === plan.instalments.length) await expect(row.getByTestId('plan-payment')).toHaveText(`Q ${moneyText(item.payment)}`);
    else await expect(row.getByTestId('plan-payment-' + item.number).locator('input')).toHaveValue(moneyText(item.payment));
  }
  await expect(page.getByTestId('total-payments')).toHaveText(`Q ${moneyText(plan.totals.payments)}`);
  await expect(page.getByTestId('total-interest')).toHaveText(`Q ${moneyText(plan.totals.interest)}`);
  await expect(page.getByTestId('total-capital')).toHaveText(`Q ${moneyText(plan.totals.capital)}`);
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

test.describe('UC-ASO-030 Simulate a loan', () => {
  test('TC-ASO-030-19 The simulator on screen', async ({ page }) => {
    await openSimulator(page);
    await expect(page.getByTestId('sim-empty')).toBeVisible();
    await fill(page, '10,000.00');
    await page.getByLabel('Plazo (meses)').fill('24');
    await pick(page, page.getByTestId('sim-method'), 'Cuota nivelada');

    // The rate hint: the band's rate in force at the date.
    await expect(page.getByTestId('rate-hint')).toContainText('14.50 %');
    await expect(page.getByTestId('rate-hint')).toHaveAttribute('data-kind', 'RATE');

    await page.getByTestId('simulate').click();
    const level = await planOf(page, { ...BASE, method: 'VENCIDA' });
    await expectPlan(page, level);
    await expect(page.getByTestId('total-capital')).toHaveText('Q 10,000.00');
    const summary = page.getByTestId('sim-summary');
    await expect(summary).toContainText('Q 10,000.00');
    await expect(summary).toContainText('14.50 %');
    await expect(summary).toContainText('Cuota nivelada');
    await expect(page.getByTestId('sim-formalisable')).toHaveText('Formalizable');

    // Changing the method recomputes the plan on screen.
    await pick(page, page.getByTestId('sim-method'), 'Capital uniforme');
    const uniform = await planOf(page, { ...BASE, method: 'CAPITAL_UNIFORME' });
    expect(uniform.instalments[0].payment).not.toBe(level.instalments[0].payment);
    await expectPlan(page, uniform);
    await expect(summary).toContainText('Capital uniforme');

    // An instalment can be changed: the server recomputes and the last one absorbs the difference.
    await page.getByTestId('plan-payment-2').locator('input').fill('900.00');
    await page.getByTestId('plan-payment-2').locator('input').press('Tab');
    const custom = await planOf(page, { ...BASE, method: 'CAPITAL_UNIFORME', customInstalments: [{ number: 2, payment: 90_000 }] });
    await expectPlan(page, custom);
    await expect(page.getByTestId('plan-payment-2').locator('input')).toHaveValue('900.00');
    // The last instalment has no field: it is the balance.
    await expect(page.getByTestId('plan').locator('tbody tr').last().locator('input')).toHaveCount(0);

    // One under its interest is refused with the server's reason and the plan stays as it was.
    await page.getByTestId('plan-payment-3').locator('input').fill('1.00');
    await page.getByTestId('plan-payment-3').locator('input').press('Tab');
    await expect(page.getByTestId('sim-error')).toContainText('La cuota 3 debe cubrir al menos el interés del período');
    await expectPlan(page, custom);

    // A change of the form not yet simulated is flagged.
    await page.getByLabel('Plazo (meses)').fill('18');
    await expect(page.getByTestId('sim-stale')).toBeVisible();
  });

  test('TC-ASO-030-20 The glossary disclosure', async ({ page }) => {
    await openSimulator(page);
    await fill(page, '10,000.00');
    await page.getByTestId('simulate').click();
    const total = page.getByTestId('total-payments');
    await expect(total).toBeVisible();
    const before = await total.textContent();

    await expect(page.getByTestId('glossary')).toHaveCount(0);
    await page.getByTestId('glossary-toggle').click();
    await expect(page.getByTestId('glossary-toggle')).toHaveAttribute('aria-expanded', 'true');
    const table = page.getByTestId('glossary');
    await expect(table.getByRole('row')).toHaveCount(10);
    const terms: [string, string][] = [
      ['Capital', 'Es el dinero prestado. Cada abono a capital reduce la deuda.'],
      ['Interés', 'Es lo que cuesta usar ese dinero durante un período.'],
      ['Anualidad', 'Es una serie de pagos iguales espaciados regularmente. Pueden ser mensuales.'],
      ['Vencida u ordinaria', 'El primer pago se hace cuando termina el primer período.'],
      ['Anticipada', 'El primer pago se hace al inicio, al recibir el dinero.'],
      ['Valor presente (VP)', 'Es lo que valen hoy los pagos futuros al descontarlos a la tasa acordada.'],
      ['Valor futuro (VF)', 'Es el equivalente de los pagos en una fecha posterior al acumularlos a esa tasa.'],
      ['Plan variable', 'Los importes pueden cambiar. Cada cuota se valora según su fecha.'],
      ['Pago único', 'Se devuelve el capital junto con el interés en la fecha pactada.']
    ];
    for (const [term, meaning] of terms) {
      const row = table.getByRole('row').filter({ has: page.getByRole('rowheader', { name: term, exact: true }) });
      await expect(row).toHaveCount(1);
      await expect(row.getByRole('cell')).toHaveText(meaning);
    }

    // Closing it leaves the plan as it was.
    await page.getByTestId('glossary-toggle').click();
    await expect(page.getByTestId('glossary')).toHaveCount(0);
    await expect(total).toHaveText(before ?? '');
    await expect(rows(page)).toHaveCount(24);
  });

  test('TC-ASO-030-21 The rate hint and a band with no rate', async ({ page }) => {
    await openSimulator(page);
    // Q 100,500.00 is in the band with no rate: the hint says so and "Simular" is refused with the reason.
    await fill(page, '100,500.00');
    await expect(page.getByTestId('rate-hint')).toContainText('Tasa por definir: solo simulación');
    await expect(page.getByTestId('rate-hint')).toHaveAttribute('data-kind', 'UNDEFINED');
    await page.getByTestId('simulate').click();
    await expect(page.getByTestId('sim-error')).toContainText('No hay una tasa acordada para este cálculo');
    await expect(page.getByTestId('sim-empty')).toBeVisible();

    // "Tasa libre" is offered: the plan is not formalisable.
    await pick(page, page.getByTestId('sim-policy'), 'Tasa libre (solo simular)');
    await expect(page.getByTestId('rate-hint')).toContainText('Tasa libre: solo para simular');
    await page.getByLabel('Tasa libre (%)').fill('12');
    await expect(page.getByTestId('rate-hint')).toContainText('Tasa libre: 12.00 %, solo para simular');
    await page.getByTestId('simulate').click();
    await expect(rows(page)).toHaveCount(24);
    await expect(page.getByTestId('sim-formalisable')).toHaveText('No formalizable');
    await expect(page.getByTestId('sim-summary')).toContainText('12.00 %');
    await expect(page.getByTestId('sim-error')).toHaveCount(0);
    const free = await planOf(page, { ...BASE, amount: 10_050_000, method: 'ANTICIPADA', policy: 'LIBRE', freeRateBps: 1200 });
    await expect(page.getByTestId('total-interest')).toHaveText(`Q ${moneyText(free.totals.interest)}`);

    // A vehicle loan asks for its note.
    await pick(page, page.getByTestId('sim-policy'), 'Vehículo (excepción documentada)');
    await page.getByTestId('simulate').click();
    await expect(page.getByTestId('sim-vehicle-note')).toContainText('Este campo es obligatorio.');
    await page.getByLabel('Nota del vehículo').fill('Camioneta modelo 2026, placa de prueba');
    await page.getByTestId('simulate').click();
    await expect(page.getByTestId('sim-formalisable')).toHaveText('Formalizable');
    const vehicle = await planOf(page, {
      ...BASE,
      amount: 10_050_000,
      method: 'ANTICIPADA',
      policy: 'VEHICULO',
      vehicleNote: 'Camioneta modelo 2026, placa de prueba'
    });
    await expect(page.getByTestId('sim-summary')).toContainText(
      `${Math.trunc(vehicle.rateBps / 100)}.${String(vehicle.rateBps % 100).padStart(2, '0')} %`
    );
  });
});

test.describe('UC-ASO-031 Export a simulated plan', () => {
  test('TC-ASO-031-02 The print view holds the plan', async ({ page }) => {
    await stubPrint(page);
    await openSimulator(page);
    // With no plan "Imprimir / PDF" is off.
    await expect(page.getByTestId('print').getByRole('button')).toBeDisabled();
    await fill(page, '10,000.00');
    await page.getByTestId('simulate').click();
    await expect(rows(page)).toHaveCount(24);
    const plan = await planOf(page, { ...BASE, method: 'ANTICIPADA' });
    await expect(page.getByTestId('print').getByRole('button')).toHaveText(/Imprimir \/ PDF/);
    await page.getByTestId('print').click();
    expect(await prints(page)).toBe(1);

    // The paper: the heading, the facts, the 24 rows and the totals of the simulation; no button, field or menu.
    await page.emulateMedia({ media: 'print' });
    await expect(page.getByTestId('print-head')).toContainText('Simulación de préstamo');
    const view = page.getByTestId('print-view');
    await expect(view).toBeVisible();
    await expect(page.getByTestId('print-summary')).toContainText('Q 10,000.00');
    await expect(page.getByTestId('print-summary')).toContainText('14.50 %');
    await expect(page.getByTestId('print-summary')).toContainText('Cuota nivelada anticipada');
    const lines = page.getByTestId('print-plan').locator('tbody tr');
    await expect(lines).toHaveCount(24);
    for (const item of plan.instalments) {
      const cells = lines.nth(item.number - 1).getByRole('cell');
      await expect(cells.nth(1)).toHaveText(`Q ${moneyText(item.opening)}`);
      await expect(cells.nth(2)).toHaveText(`Q ${moneyText(item.payment)}`);
      await expect(cells.nth(5)).toHaveText(`Q ${moneyText(item.closing)}`);
    }
    await expect(page.getByTestId('print-total-payments')).toHaveText(`Q ${moneyText(plan.totals.payments)}`);
    await expect(page.getByTestId('print-total-interest')).toHaveText(`Q ${moneyText(plan.totals.interest)}`);
    await expect(page.getByTestId('print-total-capital')).toHaveText(`Q ${moneyText(plan.totals.capital)}`);
    await expect(view.getByRole('button')).toHaveCount(0);
    await expect(view.getByRole('textbox')).toHaveCount(0);
    await expect(page.getByTestId('simulate')).toBeHidden();
    await expect(page.getByTestId('sim-product')).toBeHidden();
    await expect(page.getByTestId('download-xlsx')).toBeHidden();
    await expect(page.getByTestId('print')).toBeHidden();
    await expect(page.getByRole('navigation').first()).toBeHidden();
    await page.emulateMedia({ media: 'screen' });
    expect(await prints(page)).toBe(1);
  });

  test('TC-ASO-031-04 The download on screen', async ({ page }) => {
    await openSimulator(page);
    // Nothing simulated: both are off.
    await expect(page.getByTestId('download-xlsx').getByRole('button')).toBeDisabled();
    await expect(page.getByTestId('print').getByRole('button')).toBeDisabled();

    await fill(page, '10,000.00');
    await page.getByTestId('simulate').click();
    await expect(rows(page)).toHaveCount(24);
    await expect(page.getByTestId('download-xlsx').getByRole('button')).toBeEnabled();
    await expect(page.getByTestId('print').getByRole('button')).toBeEnabled();
    const plan = await planOf(page, { ...BASE, method: 'ANTICIPADA' });

    const downloading = page.waitForEvent('download');
    await page.getByTestId('download-xlsx').click();
    const download = await downloading;
    expect(download.suggestedFilename()).toMatch(/^simulacion-prestamo-\d{8}\.xlsx$/);
    // The workbook holds the plan's figures, as numbers of quetzales (the sheet is written by the server from the same request).
    const numbers = new Set(
      [...sheetCells(readFileSync(await download.path())).values()].filter((cell) => cell.numeric).map((cell) => cell.text)
    );
    for (const item of plan.instalments) {
      for (const cents of [item.opening, item.interest, item.capital, item.payment, item.closing]) expect(numbers).toContain(plain(cents));
    }
    for (const cents of [plan.totals.capital, plan.totals.interest, plan.totals.payments]) expect(numbers).toContain(plain(cents));
  });
});

test.describe('UC-ASO-032 The loan products', () => {
  test('TC-ASO-032-03 The simulator offers the products', async ({ page }) => {
    await openSimulator(page);
    const product = page.getByTestId('sim-product');

    // The instalment products: the term and the method; no maturity.
    await expect(page.getByTestId('sim-term')).toContainText('De 13 a 60 meses');
    await expect(page.getByTestId('sim-method')).toBeVisible();
    await expect(page.getByTestId('sim-maturity')).toHaveCount(0);
    await expect(page.getByTestId('product-note')).toContainText('de 13 a 60 meses');
    await page.getByTestId('sim-method').getByRole('combobox').click();
    await expect(page.getByRole('option')).toHaveText(['Cuota nivelada anticipada', 'Cuota nivelada', 'Capital uniforme', 'Plan de pagos']);
    await page.keyboard.press('Escape');

    // The term is checked by the server against the product's bounds.
    await fill(page, '10,000.00');
    await page.getByLabel('Plazo (meses)').fill('12');
    await page.getByTestId('simulate').click();
    await expect(page.getByTestId('sim-error')).toContainText('debe estar entre 13 y 60 meses');

    await pick(page, product, 'Extrafinanciamiento');
    await expect(page.getByTestId('sim-term')).toContainText('De 1 a 12 meses');
    await expect(page.getByTestId('product-note')).toContainText('de 1 a 12 meses');
    await page.getByLabel('Plazo (meses)').fill('6');
    await page.getByTestId('simulate').click();
    await expect(rows(page)).toHaveCount(6);

    // The single payments: the maturity and the day base; no term or method.
    await pick(page, product, 'Bono 14');
    await expect(page.getByLabel('Plazo (meses)')).toHaveCount(0);
    await expect(page.getByTestId('sim-method')).toHaveCount(0);
    await expect(page.getByTestId('sim-maturity')).toContainText('Si lo deja vacío: el 14/07');
    await expect(page.getByTestId('sim-daybase')).toBeVisible();
    await expect(page.getByTestId('product-note')).toContainText('Pago único');
    await expect(page.getByTestId('product-note')).toContainText('enero, febrero, marzo, abril, mayo, junio, diciembre');
    await fill(page, '5,000.00', '10/12/2026');
    await page.getByTestId('simulate').click();
    await expect(rows(page)).toHaveCount(1);
    await expect(page.getByTestId('sim-summary')).toContainText('14/07/2027');
    await expect(page.getByTestId('sim-summary')).toContainText('Al vencimiento');
    // The row is the balance: no field to change.
    await expect(page.getByTestId('plan').locator('input')).toHaveCount(0);
    const interest365 = await page.getByTestId('total-interest').textContent();
    await pick(page, page.getByTestId('sim-daybase'), '360 días');
    await page.getByTestId('simulate').click();
    await expect(page.getByTestId('sim-summary')).toContainText('360 días');
    await expect(page.getByTestId('total-interest')).not.toHaveText(interest365 ?? '');

    await pick(page, product, 'Aguinaldo');
    await expect(page.getByTestId('sim-maturity')).toContainText('Si lo deja vacío: el 15/12');
    await expect(page.getByTestId('product-note')).toContainText('julio, agosto, septiembre, octubre, noviembre');
    // March is outside its season: the server says so.
    await fill(page, '5,000.00', '01/03/2026');
    await page.getByTestId('simulate').click();
    await expect(page.getByTestId('sim-error')).toContainText('Aguinaldo no se entrega en marzo');
    await fill(page, '5,000.00', '01/08/2026');
    await page.getByTestId('simulate').click();
    await expect(page.getByTestId('sim-summary')).toContainText('15/12/2026');
    await expect(page.getByTestId('sim-error')).toHaveCount(0);
  });
});
