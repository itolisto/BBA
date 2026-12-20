import { expect, test } from '@playwright/test';
import { headers } from './support/api';
import { type LabourFileJson, branch0101, createEmployee, filePair, freshEmployeeCode, retire } from './support/payroll';
import { pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';

// Slice 20b: a guard's post (UC-PRL-008; BR-PRL-022). Human resources opens a guard's file of its own (files are never deleted: it
// is terminated in `finally`, after the post's start) and assigns it the demo hotel's first post (seed 110), which the seeded guard
// G-0001 also covers: an assignment never changes the contract, so nothing else needs putting back.

test('TC-PRL-008-04 A post assigned on screen', async ({ page, browser }) => {
  await signIn(page, USERS.hr);
  const employeeId = await createEmployee(page, `Guardia e2e ${Date.now()}`);
  let fileId: string | null = null;
  try {
    const opened = await page.request.post('/api/v1/payroll/employees', {
      headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
      data: {
        employeeId,
        employeeCode: freshEmployeeCode(),
        scheme: 'TURNOS',
        frequency: 'QUINCENAL',
        position: 'Agente de seguridad e2e',
        hireDate: '2026-06-01',
        workCentre: 'CE1',
        activity: 'NO_AGRICOLA',
        branchId: await branch0101(page),
        ...(await filePair(page)),
        monthlySalary: 400228
      }
    });
    expect(opened.status()).toBe(201);
    const file = (await opened.json()) as LabourFileJson;
    fileId = file.id;

    await page.goto(`/nomina/expedientes/${file.id}`);
    await expect(page.getByTestId('posts-none')).toBeVisible();
    await page.getByTestId('assign-post').click();
    const dialog = page.getByRole('dialog');
    await dialog.getByLabel('Desde').fill('01/11/2026');
    await pick(page, dialog, 'Puesto (contrato y línea)', 'CT-HOTEL-01-1');
    await dialog.getByTestId('save-post').click();

    await expect(page.getByText('Puesto asignado.')).toBeVisible();
    const rows = page.getByTestId('posts').getByTestId('post-row');
    await expect(rows).toHaveCount(1);
    await expect(rows.first()).toContainText('01/11/2026');
    await expect(rows.first()).toContainText('CT-HOTEL-01-1');
    await expect(rows.first()).toContainText('Vigente');
  } finally {
    await retire(browser, page, fileId, employeeId);
  }
});
