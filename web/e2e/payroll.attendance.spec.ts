import { type Page, expect, test } from '@playwright/test';
import { headers } from './support/api';
import {
  type LabourFileJson,
  branch0101,
  createEmployee,
  filePair,
  freshEmployeeCode,
  labourFile,
  openFile,
  recordDocument,
  retire
} from './support/payroll';
import { confirmDialog, pick } from './support/purchase-orders';
import { USERS, signIn } from './support/session';
import { personPage } from './support/suppliers';

// Slice 20c: attendance and novedades (UC-PRL-010..016, UC-PRL-047; BR-PRL-021..023). Each spec opens a period of its own month,
// never the demo's (seed 170: the fortnight before today's, with G-0001's rows, left ABIERTO), and puts back what can be put back:
// its files are terminated and its employees deactivated, its novedades emptied, its validated period reopened. Attendance rows are
// never deleted, so a spec's guard keeps its rows in its own period, which no other spec reads.

interface PeriodJson {
  id: string;
  noveltyStatus: string;
  version: number;
}

async function openPeriod(page: Page, kind: 'Q1' | 'Q2' | 'MES', month: string): Promise<PeriodJson> {
  const answer = await page.request.post('/api/v1/payroll/periods', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { kind, month }
  });
  if (answer.status() !== 201 && answer.status() !== 200) throw new Error(`period answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as PeriodJson;
}

async function period(page: Page, id: string): Promise<PeriodJson> {
  return ((await (await page.request.get(`/api/v1/payroll/periods/${id}/attendance`)).json()) as { period: PeriodJson }).period;
}

test('TC-PRL-011-04 Attendance imported from a file on screen', async ({ page, browser }) => {
  await signIn(page, USERS.hr);
  const employeeId = await createEmployee(page, `Guardia asistencia e2e ${Date.now()}`);
  const code = freshEmployeeCode();
  let fileId: string | null = null;
  try {
    const opened = await page.request.post('/api/v1/payroll/employees', {
      headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
      data: {
        employeeId,
        employeeCode: code,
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
    fileId = ((await opened.json()) as LabourFileJson).id;
    const contracts = (await (await page.request.get('/api/v1/customer-contracts?inForce=true&date=2026-10-01&size=200')).json()) as {
      items: { reference: string; customer: { code: string }; lines: { id: string; number: number }[] }[];
    };
    const hotel = contracts.items.find((contract) => contract.reference === 'CT-HOTEL-01')!;
    const post = hotel.lines.find((line) => line.number === 1)!;
    const customer = hotel.customer.code;
    const file = await labourFile(page, fileId);
    const assigned = await page.request.post(`/api/v1/payroll/employees/${fileId}/post-assignments`, {
      headers: await headers(page, { 'If-Match': `"${file.version}"` }),
      data: { contractLineId: post.id, validFrom: '2026-10-01' }
    });
    expect(assigned.status()).toBe(201);
    const q1 = await openPeriod(page, 'Q1', '2026-10');

    await page.goto(`/nomina/asistencia?periodo=${q1.id}`);
    await page.getByTestId('import-attendance').click();
    const dialog = page.getByRole('dialog');
    const csv = [
      'codigo_empleado;cliente;contrato;puesto;fecha;entrada;salida;horas;tipo;estado;descanso',
      `${code};${customer};CT-HOTEL-01;1;02/10/2026;06:00;06:00;24;TURNO;PRESENTE;no`,
      `${code};${customer};CT-HOTEL-01;1;04/10/2026;06:00;06:00;24;TURNO;PRESENTE;no`,
      `${code};${customer};CT-HOTEL-01;1;06/10/2026;;;0;TURNO;AUSENCIA;no`
    ].join('\n');
    await dialog.locator('input[type=file]').setInputFiles({ name: 'asistencia-e2e.csv', mimeType: 'text/csv', buffer: Buffer.from(csv) });
    await expect(dialog.getByTestId('import-summary')).toContainText('3 filas');
    await dialog.getByTestId('send-attendance').click();

    await expect(page.getByText('Asistencia importada.')).toBeVisible();
    const row = page.getByTestId('attendance-matrix').locator(`[data-code="${code}"]`);
    await expect(row.locator('[data-day="2026-10-02"]')).toHaveText('T');
    await expect(row.locator('[data-day="2026-10-06"]')).toHaveText('A');
    const totals = page.getByTestId('attendance-totals').locator(`[data-code="${code}"]`);
    await expect(totals).toContainText('48');
  } finally {
    await retire(browser, page, fileId, employeeId);
  }
});

test('TC-PRL-012-03 The operations head reads the demo period', async ({ page }) => {
  await signIn(page, USERS.operations);
  await page.goto('/nomina/asistencia');
  await expect(page.getByTestId('period-status')).toHaveText('Abierto');
  await expect(page.getByTestId('attendance-matrix').locator('[data-code="G-0001"]')).toBeVisible();
  await expect(page.getByTestId('import-attendance')).toHaveCount(0);
  await expect(page.getByTestId('correct-row')).toHaveCount(0);
  await expect(page.getByTestId('validate-period')).toBeEnabled();
});

test('TC-PRL-014-03 Novedades recorded on screen', async ({ page, browser }) => {
  await signIn(page, USERS.hr);
  const employeeId = await createEmployee(page, `Auxiliar novedades e2e ${Date.now()}`);
  const code = freshEmployeeCode();
  let fileId: string | null = null;
  let periodId: string | null = null;
  try {
    fileId = (await openFile(page, employeeId, code)).id;
    periodId = (await openPeriod(page, 'MES', '2026-08')).id;

    await page.goto(`/nomina/asistencia?periodo=${periodId}`);
    await page.getByTestId('record-novelties').click();
    const dialog = page.getByRole('dialog');
    await pick(page, dialog, 'Colaborador', code);
    await dialog.getByTestId('novelty-quantity-HORAS_DOBLES').getByRole('textbox').fill('4');
    await dialog.getByTestId('novelty-reason-HORAS_DOBLES').getByRole('textbox').fill('Inventario de fin de mes');
    await dialog.getByTestId('save-novelties').click();

    await expect(page.getByText('Novedades guardadas.')).toBeVisible();
    await expect(page.getByTestId('novelties').locator(`[data-code="${code}"]`)).toContainText('Horas dobles: 4 horas');
  } finally {
    if (periodId && fileId) {
      const current = await period(page, periodId);
      await page.request.put(`/api/v1/payroll/periods/${periodId}/novelties/${fileId}`, {
        headers: await headers(page, { 'If-Match': `"${current.version}"` }),
        data: { items: [] }
      });
    }
    await retire(browser, page, fileId, employeeId);
  }
});

test('TC-PRL-014-07 a fixed-salary file is not offered overtime among the novedades', async ({ page, browser }) => {
  await signIn(page, USERS.hr);
  const employeeId = await createEmployee(page, `Administrador sin horas e2e ${Date.now()}`);
  let fileId: string | null = null;
  try {
    const code = freshEmployeeCode();
    fileId = (await openFile(page, employeeId, code)).id;
    const period = await openPeriod(page, 'MES', '2026-08');
    await page.goto(`/nomina/asistencia?periodo=${period.id}`);
    await page.getByTestId('record-novelties').click();
    const dialog = page.getByRole('dialog');
    await pick(page, dialog, 'Colaborador', code);
    await expect(dialog.getByTestId('novelty-quantity-HORAS_DOBLES')).toBeVisible();
    await expect(dialog.getByTestId('novelty-quantity-HORAS_EXTRA')).toHaveCount(0);
  } finally {
    await retire(browser, page, fileId, employeeId);
  }
});

test('TC-PRL-015-04 The operations head validates a period on screen', async ({ page, browser }) => {
  const hr = await personPage(browser, USERS.hr);
  let periodId: string | null = null;
  try {
    periodId = (await openPeriod(hr, 'MES', '2026-07')).id;
    await signIn(page, USERS.operations);
    await page.goto(`/nomina/asistencia?periodo=${periodId}`);
    await expect(page.getByTestId('period-status')).toHaveText(/Abierto|Reabierto/);
    await page.getByTestId('validate-period').click();
    await confirmDialog(page, 'Validar');

    await expect(page.getByText('Novedades validadas.')).toBeVisible();
    await expect(page.getByTestId('period-status')).toHaveText('Validado');
    await expect(page.getByTestId('period-validated')).toContainText('Validado por');
    await expect(page.getByTestId('validate-period')).toHaveCount(0);
    await expect(page.getByTestId('reopen-period')).toBeVisible();
  } finally {
    if (periodId) {
      const current = await period(page, periodId);
      if (current.noveltyStatus === 'VALIDADO')
        await page.request.post(`/api/v1/payroll/periods/${periodId}/reopen`, {
          headers: await headers(page, { 'If-Match': `"${current.version}"` }),
          data: { reason: 'Prueba e2e' }
        });
    }
    await hr.context().close();
  }
});

// June 2026 is a month no other spec opens: an approved document stays on its file, and no document is approved in a validated period.
test('TC-PRL-015-06 The attendance shows the days of the approved staff documents (N-40)', async ({ page, browser }) => {
  const hr = await personPage(browser, USERS.hr);
  const finance = await personPage(browser, USERS.finance);
  const employeeId = await createEmployee(hr, `Colaborador documentos e2e ${Date.now()}`);
  let fileId: string | null = null;
  try {
    const code = freshEmployeeCode();
    fileId = (await openFile(hr, employeeId, code)).id;
    const periodId = (await openPeriod(hr, 'MES', '2026-06')).id;
    await signIn(page, USERS.operations);
    await page.goto(`/nomina/asistencia?periodo=${periodId}`);
    await expect(page.getByTestId('document-days-empty')).toBeVisible();
    // A three-day unpaid absence, approved by another person, and another still pending: only the first counts. (A suspension is no
    // longer recorded as a document since V338 HR-3, BR-PRL-047: the IGSS registers it with the run.)
    const suspension = await recordDocument(hr, fileId, {
      kind: 'AUSENCIA_SIN_GOCE',
      dateFrom: '2026-06-08',
      dateTo: '2026-06-10',
      reference: 'Acta e2e 15-06'
    });
    await recordDocument(hr, fileId, {
      kind: 'AUSENCIA_SIN_GOCE',
      dateFrom: '2026-06-15',
      dateTo: '2026-06-15',
      reference: 'Acta e2e 15-07'
    });
    const approved = await finance.request.post(`/api/v1/payroll/staff-documents/${suspension.id}/approve`, {
      headers: await headers(finance, { 'If-Match': `"${suspension.version}"` })
    });
    expect(approved.status()).toBe(200);

    await page.reload();
    await expect(page.getByTestId('document-days-section')).toBeVisible();
    const mine = page.locator(`tr[data-testid="document-days-row"][data-code="${code}"]`);
    await expect(mine).toHaveCount(1);
    await expect(mine.getByTestId('document-days-value')).toContainText('3');
    await expect(mine).toContainText('1');
  } finally {
    await retire(browser, hr, fileId, employeeId);
    await hr.context().close();
    await finance.context().close();
  }
});
