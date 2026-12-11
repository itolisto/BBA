import { type Browser, type Page } from '@playwright/test';
import { headers } from './api';
import { USERS } from './session';
import { personPage } from './suppliers';

/** A labour file's fields the specs read (UC-PRL-005). */
export interface LabourFileJson {
  id: string;
  employee: { id: string; code: string; name: string; status: string };
  employeeCode: string;
  status: 'ACTIVO' | 'BAJA';
  salaryInForce: number | null;
  version: number;
}

/** A CUI no other employee of the company has: 13 digits starting with 3, apart from the employee specs' 2 and the seeds' 1. */
export const freshCui = (): string => String(3_000_000_000_000 + Math.floor(Math.random() * 999_999_999_999));

/** An employee code no other file has: files are never deleted, a terminated one keeps its code (BR-PRL-019). */
export const freshEmployeeCode = (): string => `E2E-${Date.now().toString(36).toUpperCase()}`;

/** Registers an employee partner as [page]'s user (UC-SUP-012), with no bank details; answers its id. */
export async function createEmployee(page: Page, name: string): Promise<string> {
  const answer = await page.request.post('/api/v1/employees', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { name, cui: freshCui() }
  });
  if (answer.status() !== 201) throw new Error(`employee answered ${answer.status()}: ${await answer.text()}`);
  return ((await answer.json()) as { id: string }).id;
}

/** The id of the first company's branch 0101, read as [page]'s user (`dimension.read`). */
export async function branch0101(page: Page): Promise<string> {
  const answer = await page.request.get('/api/v1/dimensions/branches?q=0101&size=50');
  const items = ((await answer.json()) as { items: { id: string; code: string }[] }).items;
  const found = items.find((item) => item.code === '0101');
  if (!found) throw new Error('no branch 0101');
  return found.id;
}

/** Opens a fixed-salary file through the API (UC-PRL-003), hired 2026-06-01 at Q4,500.00, as [page]'s user. */
export async function openFile(page: Page, employeeId: string, code: string): Promise<LabourFileJson> {
  const answer = await page.request.post('/api/v1/payroll/employees', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: {
      employeeId,
      employeeCode: code,
      scheme: 'SALARIO_FIJO',
      frequency: 'MENSUAL',
      position: 'Auxiliar e2e',
      hireDate: '2026-06-01',
      workCentre: 'CE1',
      activity: 'NO_AGRICOLA',
      restWeekday: 7,
      branchId: await branch0101(page),
      monthlySalary: 450000
    }
  });
  if (answer.status() !== 201) throw new Error(`file answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as LabourFileJson;
}

export async function labourFile(page: Page, id: string): Promise<LabourFileJson> {
  return (await (await page.request.get(`/api/v1/payroll/employees/${id}`)).json()) as LabourFileJson;
}

/**
 * Puts the first company back as a spec found it: a file the spec opened is terminated (files are never deleted, BR-PRL-019) and
 * the employee partner it registered deactivated by the finance manager (`employee.block`; employees are never deleted either).
 */
export async function retire(browser: Browser, hr: Page, fileId: string | null, employeeId: string | null): Promise<void> {
  if (fileId) {
    const file = await labourFile(hr, fileId);
    if (file.status === 'ACTIVO')
      await hr.request.post(`/api/v1/payroll/employees/${fileId}/termination`, {
        headers: await headers(hr, { 'If-Match': `"${file.version}"` }),
        data: { terminationDate: '2026-12-01', reason: 'Prueba e2e' }
      });
  }
  if (!employeeId) return;
  const finance = await personPage(browser, USERS.finance);
  try {
    const employee = (await (await finance.request.get(`/api/v1/employees/${employeeId}`)).json()) as { version: number; status: string };
    if (employee.status === 'ACTIVO')
      await finance.request.post(`/api/v1/employees/${employeeId}/status`, {
        headers: await headers(finance, { 'If-Match': `"${employee.version}"` }),
        data: { status: 'INACTIVO', reason: 'Prueba e2e' }
      });
  } finally {
    await finance.context().close();
  }
}
