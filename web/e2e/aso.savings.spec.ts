import { readFileSync } from 'node:fs';
import { expect, test } from '@playwright/test';
import {
  createMember,
  freshMonth,
  lastDayOf,
  monthTotals,
  moneyText,
  recordMovement,
  recordPayroll,
  setInstruction
} from './support/association';
import { ensureYear } from './support/api';
import { openMenuEntry } from './support/menu';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// The association's savings screens (UC-ASO-020..026; db/seeds/200_demo_association.sql, 025_demo_asoc_profiles.sql). Every spec
// registers its own members through the API (members and savings records are never deleted: BR-ASO-003, BR-ASO-008) and leaves them,
// so no count the other association specs read moves. A payroll record is unique per member and month, and the month's list shows
// every member's records: a spec that reads a month picks a past one at random (`freshMonth`) and asserts only its own rows and
// what the API itself answers for that month. The operator (`operaciones3`) holds `association_saving.create`, the manager
// (`gerencia3`) `association_saving.void`, the administrator both.

test.describe('UC-ASO-020..026 Savings and contributions', () => {
  // BR-ASO-029: a record is refused where the ledger has no month for its date, and the seeds open 2026 only; the specs date their
  // records in 2021-2025 (`freshMonth`), so the administrator opens those years once (an opened year stays opened: UC-PER-002).
  test.beforeAll(async ({ browser }) => {
    const admin = await personPage(browser, USERS.asoAdmin);
    try {
      for (const year of [2021, 2022, 2023, 2024, 2025]) await ensureYear(admin, year);
    } finally {
      await admin.context().close();
    }
  });

  test('TC-ASO-020-09 "Ahorro por planilla" on screen', async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const member = await createMember(page, `Asociado e2e ${Date.now()}`);
    await setInstruction(page, member);
    const month = freshMonth();

    await openMenuEntry(page, 'asoc-savings');
    await expect(page.getByRole('heading', { name: 'Ahorro por planilla', level: 1 })).toBeVisible();
    await page.goto(`/asociacion/ahorro?mes=${month}`);
    await expect(page.getByTestId('savings-empty').or(page.getByTestId('savings'))).toBeVisible();
    await page.getByTestId('new-saving').click();
    const dialog = page.getByRole('dialog');
    await dialog.getByRole('combobox', { name: 'Asociado' }).fill(member.name);
    await page.getByRole('option', { name: member.name }).click();

    // The amounts are the instruction's (Q 10,000.00, 500 bps) and the employer's 300 bps; nothing differs yet.
    await expect(dialog.getByTestId('payroll-proposal')).toContainText('Se propone lo de la instrucción vigente');
    await expect(dialog.getByLabel('Salario del mes')).toHaveValue('10,000.00');
    await expect(dialog.getByLabel('Ahorro ordinario')).toHaveValue('500.00');
    await expect(dialog.getByLabel('Ahorro extraordinario')).toHaveValue('0.00');
    await expect(dialog.getByLabel('Aporte patronal')).toHaveValue('300.00');
    await expect(dialog.getByTestId('payroll-differences')).toHaveCount(0);
    await dialog.getByLabel('Referencia').fill(`PL-${Date.now()}`);

    // Another ordinary amount marks the record and asks for the reason before it is saved.
    await dialog.getByLabel('Ahorro ordinario').fill('600.00');
    await expect(dialog.getByTestId('payroll-differences')).toContainText('El ahorro ordinario no es el que espera');
    await dialog.getByTestId('save-payroll').click();
    await expect(dialog.getByText('Este campo es obligatorio.')).toBeVisible();
    await expect(dialog).toBeVisible();
    const reason = `Descuento distinto acordado ${Date.now()}`;
    await dialog.getByLabel('Motivo de la diferencia').fill(reason);
    await dialog.getByTestId('save-payroll').click();
    await expect(dialog).toHaveCount(0);

    const row = page.getByTestId('savings').locator('tbody tr').filter({ hasText: member.name });
    await expect(row).toHaveCount(1);
    await expect(row.getByTestId('saving-flagged')).toBeVisible();
    await expect(row.getByTestId('saving-reason')).toHaveText(reason);
    await expect(row.getByTestId('saving-status')).toHaveText('Registrado');
    const ledger = (await (await page.request.get(`/api/v1/association/members/${member.id}/savings`)).json()) as {
      items: { saving: { flagged: boolean; ordinary: number; reason: string } }[];
    };
    expect(ledger.items).toHaveLength(1);
    expect(ledger.items[0].saving).toMatchObject({ flagged: true, ordinary: 60000, reason });
  });

  test('TC-ASO-021-08 "Otros aportes y retiros" on screen', async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const member = await createMember(page, `Asociado e2e ${Date.now()}`);
    await openMenuEntry(page, 'asoc-movements');
    await expect(page.getByRole('heading', { name: 'Otros aportes y retiros', level: 1 })).toBeVisible();
    await page.goto(`/asociacion/movimientos?socio=${member.id}`);
    await expect(page.getByRole('combobox', { name: 'Asociado' })).toHaveValue(new RegExp(member.name));

    // A deposit through the cash desk: it joins the balances beside the form and, after, the member's card.
    await page.getByRole('combobox', { name: 'Tipo' }).click();
    await page.getByRole('option', { name: 'Aporte (depósito)', exact: true }).click();
    await page.getByRole('combobox', { name: 'Medio' }).click();
    await page.getByRole('option', { name: 'Caja', exact: true }).click();
    await page.getByLabel('Referencia').fill(`BOL-${Date.now()}`);
    await page.getByLabel('Ahorro ordinario').fill('1000.00');
    await page.getByLabel('Ahorro extraordinario').fill('500.00');
    await page.getByTestId('save-movement').click();
    await expect(page.getByTestId('movement-balances')).toContainText('Q 1,000.00');
    await expect(page.getByTestId('movement-balances')).toContainText('Q 500.00');
    await page.getByTestId('member-link').click();
    await expect(page.getByRole('heading', { name: member.name, level: 1 })).toBeVisible();
    await expect(page.getByTestId('balance-ordinary')).toContainText('Q 1,000.00');
    await expect(page.getByTestId('balance-extraordinary')).toContainText('Q 500.00');
    await expect(page.getByTestId('balance-own')).toContainText('Q 1,500.00');

    // A withdrawal over the balance is refused with the date the balance would go below zero (BR-ASO-008).
    await page.getByTestId('to-movements').click();
    await expect(page).toHaveURL(new RegExp(`/asociacion/movimientos\\?socio=${member.id}`));
    await page.getByRole('combobox', { name: 'Tipo' }).click();
    await page.getByRole('option', { name: 'Retiro', exact: true }).click();
    await page.getByRole('combobox', { name: 'Medio' }).click();
    await page.getByRole('option', { name: 'Banco', exact: true }).click();
    await page.getByLabel('Referencia').fill(`RET-${Date.now()}`);
    await page.getByLabel('Ahorro ordinario').fill('1000.01');
    const date = await page.getByLabel('Fecha').inputValue();
    await page.getByTestId('save-movement').click();
    await expect(page.getByTestId('movement-error')).toContainText('por debajo de cero');
    await expect(page.getByTestId('movement-error')).toContainText(date);
    // The same amount as the balance is allowed: a balance may reach zero.
    await page.getByLabel('Ahorro ordinario').fill('1000.00');
    await page.getByTestId('save-movement').click();
    await expect(page.getByTestId('movement-balances').getByTestId('balance-ordinary')).toContainText('Q 0.00');
  });

  test("TC-ASO-022-04 The member's savings card", async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const member = await createMember(page, `Asociado e2e ${Date.now()}`);
    await setInstruction(page, member, '2020-03', { extraMode: 'PORCENTAJE', extraBps: 100 });
    // Own savings after each record: 600.00 (the payroll record), 800.00 (a deposit), 500.00 (a withdrawal).
    await recordPayroll(page, member, '2021-05-31', { extraordinary: 10_000 });
    await recordMovement(page, member, 'DEPOSITO', '2021-06-15', { ordinary: 20_000 });
    await recordMovement(page, member, 'RETIRO', '2021-07-01', { ordinary: 30_000 });

    await page.goto(`/asociacion/socios/${member.id}`);
    await expect(page.getByTestId('savings-card')).toBeVisible();
    await expect(page.getByTestId('balance-ordinary')).toContainText(moneyText(40_000, true));
    await expect(page.getByTestId('balance-extraordinary')).toContainText(moneyText(10_000, true));
    await expect(page.getByTestId('balance-employer')).toContainText(moneyText(30_000, true));
    await expect(page.getByTestId('balance-own')).toContainText(moneyText(50_000, true));
    await expect(page.getByTestId('balance-total')).toContainText(moneyText(80_000, true));

    // The ledger shows the latest first, each with the own savings after it.
    const rows = page.getByTestId('saving-ledger').locator('tbody tr');
    await expect(rows).toHaveCount(3);
    await expect(rows.nth(0)).toContainText('Retiro');
    await expect(rows.nth(0)).toContainText('-Q 300.00');
    await expect(rows.nth(0).getByTestId('balance-after')).toContainText('Q 500.00');
    await expect(rows.nth(1)).toContainText('Depósito');
    await expect(rows.nth(1).getByTestId('balance-after')).toContainText('Q 800.00');
    await expect(rows.nth(2)).toContainText('Planilla');
    await expect(rows.nth(2).getByTestId('balance-after')).toContainText('Q 600.00');
  });

  test("TC-ASO-023-05 The simulation's disclosure on screen", async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const member = await createMember(page, `Asociado e2e ${Date.now()}`);
    // Q 1,000.00 all of 2025: 36 500 000 cent-days; at 6.00 % the yield is Q 60.00, the reserve Q 6.00 and the member's Q 54.00.
    await recordMovement(page, member, 'DEPOSITO', '2024-12-01', { ordinary: 100_000 });
    await page.goto(`/asociacion/socios/${member.id}`);
    await page.getByTestId('simulate-toggle').click();
    await page.getByLabel('Año').fill('2025');
    // The band of the savings yield has no agreement in the seeds ("Por definir"): without a scenario rate the server says so.
    await page.getByTestId('simulate').click();
    await expect(page.getByTestId('simulation-error')).toContainText('todavía no tiene una tasa de rendimiento acordada');
    await page.getByLabel('Tasa de escenario (%)').fill('6');
    await page.getByTestId('simulate').click();

    const result = page.getByTestId('simulation-result');
    await expect(page.getByTestId('simulation-source')).toHaveText('Escenario');
    await expect(result.locator('.pair', { hasText: 'Tasa' }).first()).toContainText('6.00 %');
    await expect(result.locator('.pair', { hasText: 'Hasta' })).toContainText('31/12/2025');
    await expect(result.locator('.pair', { hasText: 'Días contados' })).toContainText('365 / 365');
    await expect(result.locator('.pair', { hasText: 'Suma de saldos diarios' })).toContainText('Q 365,000.00');
    await expect(result.locator('.pair', { hasText: 'Saldo promedio' })).toContainText('Q 1,000.00');
    await expect(result.locator('.pair', { hasText: 'Rendimiento' })).toContainText('Q 60.00');
    await expect(result.locator('.pair', { hasText: 'Reserva' })).toContainText('Q 6.00');
    await expect(result.locator('.pair', { hasText: 'Parte del asociado' })).toContainText('Q 54.00');
    await expect(page.getByTestId('simulation-stored')).toContainText('no se guardó nada');
  });

  test('TC-ASO-024-05 The download on screen', async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const member = await createMember(page, `Asociado e2e ${Date.now()}`);
    await setInstruction(page, member);
    await page.goto('/asociacion/ahorro?mes=2025-03');
    const downloading = page.waitForEvent('download');
    await page.getByTestId('download-instructions').click();
    const download = await downloading;
    expect(download.suggestedFilename()).toBe('instrucciones-planilla-2025-03.csv');
    const text = readFileSync(await download.path(), 'utf8');
    expect(text.startsWith('﻿')).toBe(true);
    expect(text).toContain('Código patronal');
    expect(text).toContain(member.name);
  });

  test("TC-ASO-025-07 A void on the member's ledger", async ({ page, browser }) => {
    const operator = await personPage(browser, USERS.asoOperations);
    const admin = await personPage(browser, USERS.asoAdmin);
    try {
      const member = await createMember(operator, `Asociado e2e ${Date.now()}`);
      const deposit = await recordMovement(operator, member, 'DEPOSITO', '2021-06-15', { ordinary: 100_000 });

      // The manager did not record it: "Anular" asks for the reason and the row shows ANULADO.
      await signIn(page, USERS.asoManager);
      await page.goto(`/asociacion/socios/${member.id}`);
      await expect(page.getByTestId('balance-ordinary')).toContainText('Q 1,000.00');
      const row = page.getByTestId('saving-ledger').locator(`tbody tr[data-number="${deposit.number}"]`);
      await row.getByRole('button', { name: 'Anular' }).click();
      const dialog = page.getByRole('dialog');
      const confirm = dialog.getByRole('button', { name: 'Anular registro' });
      await expect(confirm).toBeDisabled();
      await dialog.getByLabel('Motivo').fill('Registrado por error');
      await confirm.click();
      await expect(dialog).toHaveCount(0);
      await expect(row.getByTestId('saving-status')).toHaveText('Anulado');
      await expect(row).toHaveAttribute('data-status', 'ANULADO');
      await expect(page.getByTestId('balance-ordinary')).toContainText('Q 0.00');

      // The administrator holds both permissions but recorded this one: "Anular" is off and says why (BR-APR-007).
      const own = await recordMovement(admin, member, 'DEPOSITO', '2021-06-20', { ordinary: 50_000 });
      await admin.goto(`/asociacion/socios/${member.id}`);
      const ownRow = admin.getByTestId('saving-ledger').locator(`tbody tr[data-number="${own.number}"]`);
      await expect(ownRow.getByRole('button', { name: 'Anular' })).toBeDisabled();
      await expect(ownRow.getByTestId('void-barred')).toContainText('Usted lo registró');
    } finally {
      await operator.context().close();
      await admin.context().close();
    }
  });

  test("TC-ASO-026-05 The month's list on screen", async ({ page }) => {
    await signIn(page, USERS.asoOperations);
    const month = freshMonth();
    const plain = await createMember(page, `Asociado e2e ${Date.now()}`);
    const marked = await createMember(page, `Asociado e2e ${Date.now() + 1}`);
    await setInstruction(page, plain);
    await setInstruction(page, marked);
    await recordPayroll(page, plain, lastDayOf(month));
    const reason = `Descuento distinto acordado ${Date.now()}`;
    await recordPayroll(page, marked, lastDayOf(month), { ordinary: 60_000, reason });

    await page.goto(`/asociacion/ahorro?mes=${month}`);
    const rows = page.getByTestId('savings').locator('tbody tr');
    // Flagged first, whatever else the month holds from other runs; the record is marked and carries its reason.
    await expect(rows.first()).toHaveAttribute('data-flagged', 'true');
    const flagged = rows.filter({ hasText: marked.name });
    await expect(flagged).toHaveCount(1);
    await expect(flagged.getByTestId('saving-flagged')).toBeVisible();
    await expect(flagged.getByTestId('saving-reason')).toHaveText(reason);
    await expect(rows.filter({ hasText: plain.name }).getByTestId('saving-flagged')).toHaveCount(0);

    // The totals are the API's (aggregated in SQL, whatever the page).
    const totals = await monthTotals(page, month);
    await expect(page.getByTestId('total-ordinary')).toContainText(moneyText(totals.ordinary, true));
    await expect(page.getByTestId('total-extraordinary')).toContainText(moneyText(totals.extraordinary, true));
    await expect(page.getByTestId('total-employer')).toContainText(moneyText(totals.employer, true));
  });
});
