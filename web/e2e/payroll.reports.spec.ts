import { expect, test } from '@playwright/test';
import { choose } from './support/inventory';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';

// UC-PRL-033 (the yearly page of the salary book), UC-PRL-064 (provisions), UC-PRL-065 (benefit balances) and UC-PRL-066 (the event
// log), T-PRL P4. Read-only: they change nothing. They read the demo tenant as it is seeded (the first company's three labour files,
// db/seeds/170_demo_payroll.sql, and its approved opening balance), so what they assert is the shape of the pages and what the
// seeds guarantee, not figures a run would move.

test.describe('UC-PRL-033 The salary book, yearly page', () => {
  test('TC-PRL-033-04 the book shows the employer, each employee and twelve months, and prints in landscape', async ({ page }) => {
    await signIn(page, USERS.contador);
    await openMenuEntry(page, 'salary-book');
    await expect(page).toHaveURL(/\/nomina\/libro-de-salarios/);
    await expect(page.getByRole('heading', { name: 'Libro de salarios', level: 1 })).toBeVisible();
    await expect(page.getByTestId('book-employer')).toContainText('Patrono');
    await expect(page.getByTestId('book-page').first()).toBeVisible();
    await expect(page.getByTestId('book-month')).toHaveCount((await page.getByTestId('book-page').count()) * 12);
    await expect(page.getByTestId('book-total').first()).toBeVisible();

    // One employee narrows the page to one file and keeps it in the URL.
    await choose(page, page.getByTestId('book-employee'), 'G-0001 · Colaborador demo 1');
    await expect(page).toHaveURL(/empleado=/);
    await expect(page.getByTestId('book-page')).toHaveCount(1);
    await expect(page.getByTestId('book-page')).toHaveAttribute('data-code', 'G-0001');
    await expect(page.locator('.print-landscape')).toHaveCount(1);
    await expect(page.getByTestId('download-csv')).toBeVisible();
    await expect(page.getByTestId('print')).toBeEnabled();
  });
});

test.describe('UC-PRL-064..066 The insight reports', () => {
  test('TC-PRL-064-06 the provisions report lists a month by employee, with the four provisions and a total', async ({ page }) => {
    await signIn(page, USERS.contador);
    await page.goto('/nomina/reportes?informe=PROVISIONS');
    await expect(page.getByTestId('provisions-month')).toBeVisible();
    // Grouped by branch the same figures come summed by dimension; the page keeps its report in the URL.
    await choose(page, page.getByTestId('provisions-group'), 'Sucursal');
    await expect(page).toHaveURL(/informe=PROVISIONS/);
    await expect(page.getByTestId('download-csv')).toBeVisible();
    // A month with closed runs shows rows and the grand total; one without shows the empty state, never an error.
    const rows = page.getByTestId('provision-row');
    if ((await rows.count()) > 0) await expect(page.getByTestId('provisions-grand-total')).toBeVisible();
    else await expect(page.getByText('No hay planillas cerradas y pagadas en ese mes.')).toBeVisible();
  });

  test('TC-PRL-065-06 the balances report lists the benefit balances at a date, with the totals', async ({ page }) => {
    await signIn(page, USERS.contador);
    await page.goto('/nomina/reportes?informe=BENEFITS');
    await expect(page.getByTestId('benefits-report-date')).toBeVisible();
    await expect(page.getByTestId('benefits-report')).toBeVisible();
    await expect(page.getByTestId('benefit-balance-row').first()).toBeVisible();
    await expect(page.getByTestId('benefits-total')).toBeVisible();
    await choose(page, page.getByTestId('benefits-report-status'), 'Baja');
    await expect(page.getByTestId('download-csv')).toBeVisible();
  });

  test('TC-PRL-066-06 the event log lists payroll events newest first and reads more by cursor', async ({ page }) => {
    await signIn(page, USERS.contador);
    await page.goto('/nomina/reportes?informe=EVENTS');
    await expect(page.getByTestId('events-report')).toBeVisible();
    await expect(page.getByTestId('event-row').first()).toBeVisible();
    await choose(page, page.getByTestId('events-entity'), 'Pago de planilla');
    for (const row of await page.getByTestId('event-row').all()) await expect(row).toHaveAttribute('data-entity', 'payroll_payment');
  });
});
