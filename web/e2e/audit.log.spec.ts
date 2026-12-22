import { expect, test } from '@playwright/test';
import { CLOSE_YEAR, ensureYear, headers, periodsOf, setPeriod } from './support/api';
import { deactivate, newPerson, profileId } from './support/people';
import { USERS, signIn } from './support/session';
import { openMenuEntry } from './support/menu';

// UC-AUD-001 and UC-AUD-002.

test('TC-AUD-001-01 read the log on screen', async ({ page }) => {
  await signIn(page, USERS.admin);
  // A month of the seeded year that no spec posts into: closed and reopened, so three CRITICAL events exist now: the close and the
  // reopening's request by the administrator, then its approval by the finance manager (UC-PER-004, UC-PER-005 since slice 13a).
  // Since slice 13a a past year with no documents: today's months may hold a close (support/api.ts, CLOSE_YEAR).
  const year = CLOSE_YEAR;
  await ensureYear(page, year);
  const periods = await periodsOf(page, year);
  const month = 2;
  // A month of a past year, never FUTURE.
  const original = periods.find((period) => period.month === month)!.status as 'OPEN' | 'CLOSED';
  try {
    await setPeriod(page, year, month, 'CLOSED');
    await setPeriod(page, year, month, 'OPEN');
    await openMenuEntry(page, 'audit-log');
    await page.getByRole('combobox', { name: 'Severidad' }).click();
    await page.getByRole('option', { name: 'Crítico', exact: true }).click();
    await expect(page).toHaveURL(/severidad=CRITICAL/);
    const rows = page.getByTestId('audit-log').locator('tbody tr');
    await expect(rows.nth(0)).toHaveAttribute('data-action', 'period.reopen');
    await expect(rows.nth(1)).toHaveAttribute('data-action', 'period.reopen_request');
    await expect(rows.nth(2)).toHaveAttribute('data-action', 'period.close');
    await expect(rows.nth(0)).toContainText('Finanzas Demo');
    await expect(rows.nth(1)).toContainText('Administrador');
    await expect(rows.nth(0)).toContainText('Crítico');
    await page.getByTestId('clear-filters').click();
    await expect(page).not.toHaveURL(/severidad=/);
    await expect(page.getByTestId('audit-log').locator('tbody tr[data-action="auth.sign_in"]').first()).toBeVisible();
  } finally {
    await setPeriod(page, year, month, original);
  }
});

test('TC-AUD-002-01 see what changed', async ({ page, browser }) => {
  await signIn(page, USERS.admin2);
  const person = await newPerson(page, browser, 'Persona Auditada');
  try {
    const user = (await (await page.request.get(`/api/v1/users/${person.id}`)).json()) as { version: number };
    const answer = await page.request.patch(`/api/v1/users/${person.id}`, {
      data: { profileId: await profileId(page, 'CONTADOR') },
      headers: await headers(page, { 'If-Match': `"${user.version}"` })
    });
    expect(answer.ok()).toBe(true);
    await page.goto('/bitacora?accion=user.update');
    await page.getByTestId('audit-log').locator('tbody tr').first().getByTestId('open-event').click();
    const dialog = page.getByTestId('audit-event');
    await expect(dialog).toContainText('Usuario modificado');
    await expect(page.getByTestId('audit-changes')).toContainText('Perfil');
  } finally {
    await deactivate(page, person.id);
  }
});

// UC-AUD-003.

test('TC-AUD-003-01 export on screen', async ({ page }) => {
  await signIn(page, USERS.admin);
  // Without both dates the file is not asked for: the screen says so.
  await page.goto('/bitacora');
  await page.getByTestId('audit-export').getByRole('button').click();
  await expect(page.getByText('Elija Desde y Hasta para exportar.')).toBeVisible();
  // With a range, the events on screen as a file; the export is itself an event, WARNING.
  await page.goto('/bitacora?desde=2026-01-01&hasta=2026-12-31');
  const download = page.waitForEvent('download');
  await page.getByTestId('audit-export').getByRole('button').click();
  expect((await download).suggestedFilename()).toBe('bitacora-2026-01-01-2026-12-31.csv');
  await page.goto('/bitacora?accion=audit.export');
  const first = page.getByTestId('audit-log').locator('tbody tr').first();
  await expect(first).toHaveAttribute('data-action', 'audit.export');
  await expect(first).toContainText('Bitácora exportada');
  await expect(first).toContainText('Alerta');

  // The auditor reads the log but does not export it (audit.export is ADMIN's until slice 23b).
  await page.context().clearCookies();
  await signIn(page, USERS.auditor);
  await page.goto('/bitacora');
  await expect(page.getByRole('heading', { name: 'Bitácora de auditoría' })).toBeVisible();
  await expect(page.getByTestId('audit-export')).toHaveCount(0);
});
