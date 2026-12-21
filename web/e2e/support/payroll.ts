import { type APIResponse, type Browser, type Page } from '@playwright/test';
import { headers } from './api';
import { operatorBody } from './operator';
import { USERS } from './session';
import { personPage } from './suppliers';

/** A labour file's fields the specs read (UC-PRL-005). */
export interface LabourFileJson {
  id: string;
  employee: { id: string; code: string; name: string; status: string };
  employeeCode: string;
  status: 'ACTIVO' | 'BAJA' | 'ALTA_REGISTRADA' | 'ALTA_RETIRADA';
  paymentMethod: 'TRANSFERENCIA' | 'CHEQUE';
  salaryInForce: number | null;
  hireDate?: string;
  department?: string | null;
  version: number;
}

/** A CUI no other employee of the company has: 13 digits starting with 3, apart from the employee specs' 2 and the seeds' 1. */
export const freshCui = (): string => String(3_000_000_000_000 + Math.floor(Math.random() * 999_999_999_999));

/** An employee code no other file has: files are never deleted, a terminated one keeps its code (BR-PRL-019). */
export const freshEmployeeCode = (): string => `E2E-${Date.now().toString(36).toUpperCase()}`;

/** Registers an employee partner (UC-SUP-012) with verified bank details; answers its id. */
export async function createEmployee(page: Page, name: string): Promise<string> {
  // A run is refused at its sending while a transfer recipient's bank details are unverified (RUN-1, BR-SUP-023), and an employee a spec
  // leaves in a month stays in that month's run: every employee is made with a verified bank.
  return createVerifiedEmployee(page.context().browser()!, name);
}

/** The id of the first company's branch 0101, read as [page]'s user (`dimension.read`). */
export async function branch0101(page: Page): Promise<string> {
  const answer = await page.request.get('/api/v1/dimensions/branches?q=0101&size=50');
  const items = ((await answer.json()) as { items: { id: string; code: string }[] }).items;
  const found = items.find((item) => item.code === '0101');
  if (!found) throw new Error('no branch 0101');
  return found.id;
}

/** The id of a dimension value of [kind] (`cost-centers`, `business-lines`) by its code, read as [page]'s user (`dimension.read`). */
async function dimensionByCode(page: Page, kind: 'cost-centers' | 'business-lines', code: string): Promise<string> {
  const answer = await page.request.get(`/api/v1/dimensions/${kind}?size=200`);
  const found = ((await answer.json()) as { items: { id: string; code: string }[] }).items.find((item) => item.code === code);
  if (!found) throw new Error(`no ${kind} ${code}`);
  return found.id;
}

/** The pair of cost centre (01 Administración) and business line (08 Corporativo) every file needs to be paid (T-PRL P2, BR-PRL-041). */
export async function filePair(page: Page): Promise<{ costCentreId: string; businessLineId: string }> {
  return {
    costCentreId: await dimensionByCode(page, 'cost-centers', '01'),
    businessLineId: await dimensionByCode(page, 'business-lines', '08')
  };
}

/**
 * Opens a fixed-salary file through the API (UC-PRL-003), hired on [hireDate] (2026-06-01 by default) at [monthlySalary] (Q4,500.00),
 * as [page]'s user, on the pair of cost centre and business line a run needs (BR-PRL-041); [frequency] is `MENSUAL` unless the file is
 * paid in two halves (`MENSUAL_ANTICIPO`, BR-PRL-021).
 */
export async function openFile(
  page: Page,
  employeeId: string,
  code: string,
  hireDate = '2026-06-01',
  frequency: 'MENSUAL' | 'MENSUAL_ANTICIPO' = 'MENSUAL',
  monthlySalary = 450000,
  salaryFrom?: string,
  // Other fields of the file's request (the ISR method of an operator-set file, UC-PRL-089).
  extra: Record<string, unknown> = {}
): Promise<LabourFileJson> {
  const answer = await page.request.post('/api/v1/payroll/employees', {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: {
      employeeId,
      employeeCode: code,
      scheme: 'SALARIO_FIJO',
      frequency,
      position: 'Auxiliar e2e',
      hireDate,
      workCentre: 'CE1',
      activity: 'NO_AGRICOLA',
      restWeekday: 7,
      // A file opened through the API starts with both permissions off (BR-PRL-070): these specs pay overtime and productivity.
      overtimeAllowed: true,
      productivityAllowed: true,
      branchId: await branch0101(page),
      ...(await filePair(page)),
      monthlySalary,
      // The minimum wages are seeded from 2026-01-01: a file hired earlier says from when its salary runs (UC-PRL-003).
      ...(salaryFrom ? { salaryFrom } : {}),
      ...extra
    }
  });
  if (answer.status() !== 201) throw new Error(`file answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as LabourFileJson;
}

export async function labourFile(page: Page, id: string): Promise<LabourFileJson> {
  return (await (await page.request.get(`/api/v1/payroll/employees/${id}`)).json()) as LabourFileJson;
}

/**
 * Puts the first company back as a spec found it: what a spec left pending on a file it opened is closed (files are never deleted,
 * BR-PRL-019; since V338 HR-1 none is ended here) and the employee partner it registered deactivated by the finance manager (`employee.block`; employees are never deleted either).
 */
export async function retire(browser: Browser, hr: Page, fileId: string | null, employeeId: string | null): Promise<void> {
  if (!fileId && !employeeId) return;
  const finance = await personPage(browser, USERS.finance);
  try {
    if (fileId) {
      // T-PRL P3: a change or a document left pending is rejected by the finance manager, who holds `payroll_change.approve`.
      await resolvePending(finance, fileId);
      // V338 HR-1: UC-PRL-009 is retired, so a file can no longer be ended here (a Baja is a movement a run's approval authorises).
      // The file stays active; it is the employee partner that is deactivated below. A spec that needs the file
      // out of the later payrolls records and authorises a Baja through `payroll.movements` (HR-1 stage 5: none does yet).
    }
    if (!employeeId) return;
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

/** A labour file's payment method, as the file shows it (T-PRL P1, UC-PRL-003). */
export type PaymentMethod = 'TRANSFERENCIA' | 'CHEQUE';

/** The labour file of an employee code, read as [page]'s user (`payroll.read`). */
export async function fileByCode(page: Page, code: string): Promise<LabourFileJson> {
  const answer = await page.request.get(`/api/v1/payroll/employees?q=${encodeURIComponent(code)}&size=200`);
  const found = ((await answer.json()) as { items: LabourFileJson[] }).items.find((item) => item.employeeCode === code);
  if (!found) throw new Error(`labour file ${code} not found`);
  return labourFile(page, found.id);
}

/**
 * Changes how a file's employee is paid, as human resources, through the file-change request of the scope `PAGO` (UC-PRL-112) that the
 * finance manager authorises (UC-PRL-117, `payroll_change.approve`, another person; V338 HR-3 retired the direct change), in a browser
 * context of its own so [hr]'s session is left alone; answers the file before the change. The method already in force changes nothing.
 */
export async function setPaymentMethod(hr: Page, fileId: string, paymentMethod: PaymentMethod): Promise<LabourFileJson> {
  const before = await labourFile(hr, fileId);
  if (before.paymentMethod === paymentMethod) return before;
  const request = await proposeFileChange(hr, fileId, 'PAGO', { paymentMethod: before.paymentMethod }, { paymentMethod });
  const browser = hr.context().browser();
  if (!browser) throw new Error('no browser to sign the approver in');
  const finance = await personPage(browser, USERS.finance);
  try {
    const answer = await finance.request.post(`/api/v1/payroll/file-changes/${request.id}/approve`, {
      headers: await headers(finance, { 'If-Match': `"${request.version}"` })
    });
    if (answer.status() !== 200) throw new Error(`file change approval answered ${answer.status()}: ${await answer.text()}`);
  } finally {
    await finance.context().close();
  }
  return before;
}

/**
 * Registers an employee with bank details set by the accountant and verified by the finance manager (BR-SUP-023), so that a run can
 * pay it by transfer; answers its id. The employee is deactivated by `retire`, as every spec's.
 */
export async function createVerifiedEmployee(browser: Browser, name: string): Promise<string> {
  const accountant = await personPage(browser, USERS.contador);
  const finance = await personPage(browser, USERS.finance);
  try {
    const created = await accountant.request.post('/api/v1/employees', {
      headers: await headers(accountant, { 'Idempotency-Key': crypto.randomUUID() }),
      data: {
        name,
        cui: freshCui(),
        bankName: 'Banco Demo',
        bankAccountType: 'MONETARIA',
        bankAccountNumber: `0008${Date.now() % 1_000_000}`
      }
    });
    if (created.status() !== 201) throw new Error(`employee answered ${created.status()}: ${await created.text()}`);
    const employee = (await created.json()) as { id: string; version: number };
    const verified = await finance.request.post(`/api/v1/employees/${employee.id}/verify-bank`, {
      headers: await headers(finance, { 'If-Match': `"${employee.version}"` })
    });
    if (verified.status() !== 200) throw new Error(`verification answered ${verified.status()}: ${await verified.text()}`);
    return employee.id;
  } finally {
    await accountant.context().close();
    await finance.context().close();
  }
}

/**
 * The finance manager verifies the bank details of every employee still unverified (BR-SUP-023): a run is refused at its sending while a
 * transfer recipient's details are unverified (`PRL_BANK_NOT_VERIFIED`, RUN-1), and the demo's A-0001 comes with none verified.
 */
export async function verifyEveryBank(browser: Browser): Promise<void> {
  const finance = await personPage(browser, USERS.finance);
  try {
    const listed = await finance.request.get('/api/v1/employees?bankVerified=false&size=200');
    const items = ((await listed.json()) as { items: { id: string; version: number; bankAccountNumber: string | null }[] }).items;
    for (const employee of items.filter((item) => item.bankAccountNumber)) {
      const answer = await finance.request.post(`/api/v1/employees/${employee.id}/verify-bank`, {
        headers: await headers(finance, { 'If-Match': `"${employee.version}"` })
      });
      if (answer.status() >= 500) throw new Error(`verification answered ${answer.status()}: ${await answer.text()}`);
    }
  } finally {
    await finance.context().close();
  }
}

/** A run as the specs read it through the API. */
export interface RunJson {
  id: string;
  number: string;
  status: string;
  version: number;
  periodMonth: string;
  entryNumber: string | null;
  /** The bank of the advance's cut (RUN-2, UC-PRL-081); null until chosen. */
  bankAccountId?: string | null;
  /** The cut of an advance (RUN-2); null on every other run. */
  advance?: {
    generalRateBp: number;
    advanceAccountId: string | null;
    excessConfirmed: boolean;
    zeroConfirmed: boolean;
    monthConfirmed: boolean;
    loadConfirmedBy: string | null;
    loadCurrent: boolean;
    revisions: number;
    employees: {
      employeeId: string;
      employeeCode: string;
      mode: string;
      amount: number;
      salary: number;
      earnedTo15: number;
      ceiling: number;
    }[];
  } | null;
  /** The payment lots (RUN-1, BR-PRL-051), oldest first; empty before the approval. */
  lots: { id: string; number: string; status: string; amount: number; sequence: number }[];
  heldCases: { id: string; employeeCode: string; stage: string }[];
  employees: {
    fileId: string;
    employeeCode: string;
    paymentMethod: string;
    net: number;
    lines: { concept: string; amount: number }[];
  }[];
}

/** Opens the period of [kind] (`MES`, `Q1`, `Q2`) of [month] as human resources and validates its novedades as the operations head, over the API (UC-PRL-010, UC-PRL-016). */
export async function validatedPeriod(
  people: { hr: Page; operations: Page },
  month: string,
  kind: 'MES' | 'Q1' | 'Q2' = 'MES'
): Promise<string> {
  const { hr, operations } = people;
  const opened = await hr.request.post('/api/v1/payroll/periods', {
    headers: await headers(hr, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { kind, month }
  });
  if (opened.status() !== 200 && opened.status() !== 201) throw new Error(`period answered ${opened.status()}: ${await opened.text()}`);
  const id = ((await opened.json()) as { id: string }).id;
  const read = (await (await operations.request.get(`/api/v1/payroll/periods/${id}/attendance`)).json()) as {
    period: { version: number; noveltyStatus?: string };
  };
  if (read.period.noveltyStatus !== 'VALIDADO') {
    const validated = await operations.request.post(`/api/v1/payroll/periods/${id}/validate`, {
      headers: await headers(operations, { 'If-Match': `"${read.period.version}"` })
    });
    if (validated.status() !== 200) throw new Error(`validation answered ${validated.status()}: ${await validated.text()}`);
  }
  return id;
}

/** One step of a run's flow over the API as [page]'s user: `submit`, `review`, `approve`, `reject` (a return), `void` (nothing is closed since RUN-1). */
export async function runStep(page: Page, run: RunJson, step: string, data?: Record<string, unknown>): Promise<RunJson> {
  // The submission names the report the sender checked (UC-PRL-021): an ordinary run and an advance get their cards and report first,
  // as the person who sends them; the other kinds send no body.
  let body = data;
  if (step === 'submit') {
    // Another spec may have made an employee since the last verification: the submission refuses an unverified transfer recipient.
    await verifyEveryBank(page.context().browser()!);
    body = (await operatorBody(page, run.id)) ?? data;
  }
  const extra: Record<string, string> = { 'If-Match': `"${run.version}"` };
  const answer = await page.request.post(`/api/v1/payroll/runs/${run.id}/${step}`, { headers: await headers(page, extra), data: body });
  if (answer.status() !== 200) throw new Error(`${step} answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as RunJson;
}

/** Opens the period of [kind] of [month] as human resources and leaves its novedades open (UC-PRL-010): the fortnight an advance takes needs no validation. */
export async function openedPeriod(hr: Page, month: string, kind: 'MES' | 'Q1' | 'Q2' = 'Q1'): Promise<string> {
  const opened = await hr.request.post('/api/v1/payroll/periods', {
    headers: await headers(hr, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { kind, month }
  });
  if (opened.status() !== 200 && opened.status() !== 201) throw new Error(`period answered ${opened.status()}: ${await opened.text()}`);
  return ((await opened.json()) as { id: string }).id;
}

/** A pay change as the specs read it over the API (UC-PRL-051): the fields they assert on. */
export interface PayChangeJson {
  id: string;
  kind: string;
  amount: number;
  effectiveFrom: string;
  status: 'BORRADOR' | 'PENDIENTE' | 'DEVUELTA' | 'APROBADO' | 'RECHAZADO' | 'DESCARTADA';
  proposedBy: string;
  version: number;
  rejectReason: string | null;
}

/** A file-change request as the specs read it over the API (UC-PRL-112, UC-PRL-115): the fields they assert on. */
export interface FileChangeJson {
  id: string;
  number: string;
  scope: string;
  status: 'BORRADOR' | 'PENDIENTE' | 'DEVUELTA' | 'AUTORIZADA' | 'NO_AUTORIZADA' | 'DESCARTADA';
  revision: number;
  proposedBy: string;
  version: number;
  decisionNote: string | null;
  before: Record<string, unknown>;
  after: Record<string, unknown>;
}

/** A staff document as the specs read it over the API (UC-PRL-056). */
export interface StaffDocumentJson {
  id: string;
  kind: string;
  status: 'PENDIENTE' | 'DEVUELTA' | 'APROBADO' | 'RECHAZADO';
  recordedBy: string;
  version: number;
}

/** Proposes a pay change of a labour file as [page]'s user (`payroll.employee`, UC-PRL-051); answers the change. */
export async function proposeChange(page: Page, fileId: string, data: Record<string, unknown>): Promise<PayChangeJson> {
  const answer = await page.request.post(`/api/v1/payroll/employees/${fileId}/pay-changes`, {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { support: 'Prueba e2e', ...data }
  });
  if (answer.status() !== 201) throw new Error(`pay change answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as PayChangeJson;
}

/** Approves a pay change as [page]'s user (`payroll_change.approve`, not its proposer, UC-PRL-053): a salary needs [salary] typed back. */
export async function approveChange(page: Page, change: PayChangeJson, salary?: number): Promise<PayChangeJson> {
  const answer = await page.request.post(`/api/v1/payroll/pay-changes/${change.id}/approve`, {
    headers: await headers(page, { 'If-Match': `"${change.version}"` }),
    ...(salary === undefined ? {} : { data: { salary } })
  });
  if (answer.status() !== 200) throw new Error(`approval answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as PayChangeJson;
}

/** A labour file's pay changes, newest first, as [page]'s user reads them (`payroll.read`, UC-PRL-052). */
export async function changesOf(page: Page, fileId: string): Promise<PayChangeJson[]> {
  const answer = await page.request.get(`/api/v1/payroll/pay-changes?employeeId=${fileId}&size=100`);
  return ((await answer.json()) as { items: PayChangeJson[] }).items;
}

/** Proposes a file change (UC-PRL-112) as [page]'s user (`payroll.employee`); answers the request. */
export async function proposeFileChange(
  page: Page,
  fileId: string,
  scope: string,
  before: Record<string, unknown>,
  after: Record<string, unknown>,
  support = 'Prueba e2e',
  draft = false
): Promise<FileChangeJson> {
  const answer = await page.request.post(`/api/v1/payroll/employees/${fileId}/file-changes`, {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { scope, before, after, support, draft }
  });
  if (answer.status() !== 201) throw new Error(`file change answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as FileChangeJson;
}

/** A labour file's file-change requests, newest first, as [page]'s user reads them (`payroll.read`, UC-PRL-115). */
export async function fileChangesOf(page: Page, fileId: string): Promise<FileChangeJson[]> {
  const answer = await page.request.get(`/api/v1/payroll/file-changes?employeeId=${fileId}&size=100`);
  return ((await answer.json()) as { items: FileChangeJson[] }).items;
}

/** A labour file's staff documents, as [page]'s user reads them (`payroll.read`, UC-PRL-057). */
export async function documentsOf(page: Page, fileId: string): Promise<StaffDocumentJson[]> {
  const answer = await page.request.get(`/api/v1/payroll/staff-documents?employeeId=${fileId}&size=100`);
  return ((await answer.json()) as { items: StaffDocumentJson[] }).items;
}

/** Records a staff document of a labour file as [page]'s user (`payroll.employee`, UC-PRL-056). */
export async function recordDocument(page: Page, fileId: string, data: Record<string, unknown>): Promise<StaffDocumentJson> {
  const answer = await page.request.post(`/api/v1/payroll/employees/${fileId}/staff-documents`, {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data
  });
  if (answer.status() !== 201) throw new Error(`document answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as StaffDocumentJson;
}

/**
 * Lets nothing of a file wait for a decision: every pay change still `PENDIENTE` is closed and every staff document returned by [decider] (a
 * holder of `payroll_change.approve` who did not write it), because a pending paper stops a run's submission (UC-PRL-021, E5).
 * A refusal is let go: the paper stays for whoever proposed it (the caller then resolves it with another user).
 */
export async function resolvePending(decider: Page, fileId: string): Promise<void> {
  for (const change of await changesOf(decider, fileId)) {
    if (change.status !== 'PENDIENTE') continue;
    await decider.request.post(`/api/v1/payroll/pay-changes/${change.id}/reject`, {
      headers: await headers(decider, { 'If-Match': `"${change.version}"` }),
      data: { reason: 'Prueba e2e' }
    });
  }
  for (const document of await documentsOf(decider, fileId)) {
    if (document.status !== 'PENDIENTE') continue;
    await decider.request.post(`/api/v1/payroll/staff-documents/${document.id}/reject`, {
      headers: await headers(decider, { 'If-Match': `"${document.version}"` }),
      data: { reason: 'Prueba e2e' }
    });
  }
  // V338 HR-3: a file change left pending is closed "No autorizada" (a draft or a returned one waits for its proposer, who retires the file).
  for (const change of await fileChangesOf(decider, fileId)) {
    if (change.status !== 'PENDIENTE') continue;
    await decider.request.post(`/api/v1/payroll/file-changes/${change.id}/close`, {
      headers: await headers(decider, { 'If-Match': `"${change.version}"` }),
      data: { note: 'Prueba e2e' }
    });
  }
  // T-PRL P4: the benefit accounts' pending papers and paid applications are let go too (`clearBenefits`).
  await clearBenefits(decider, fileId);
}

/**
 * The id of the demo's BAC account in quetzales as [page]'s user reads it (`bank.read`: human resources does not hold it): the bank an
 * advance's cut names in the specs, the one treasury pays it from on screen (`PRL_LOT_BANK_MISMATCH` for another).
 */
export async function advanceBankId(page: Page): Promise<string> {
  const banks = (await (await page.request.get('/api/v1/bank-accounts?active=true&size=200')).json()) as {
    items: { id: string; name: string }[];
  };
  const bank = banks.items.find((item) => item.name.includes('BAC Monetaria quetzales'));
  if (!bank) throw new Error('no BAC account');
  return bank.id;
}

/**
 * Sets the cut of the draft advance [run] as its preparer [page] over the API and seals its load (RUN-2, UC-PRL-081, UC-PRL-082): the
 * general rate and the account the run was prepared with (the role `PAYROLL_ADVANCES`), the bank [bankAccountId], the month and the
 * excess confirmed, and the load confirmed by the same person who sends it. The answer of each call feeds the next (the versions).
 */
export async function sealedAdvance(page: Page, run: RunJson, bankAccountId: string): Promise<RunJson> {
  if (!run.advance?.advanceAccountId) throw new Error('the advance has no account');
  const cut = await page.request.put(`/api/v1/payroll/runs/${run.id}/advance-rules`, {
    headers: await headers(page, { 'If-Match': `"${run.version}"` }),
    data: {
      generalRateBp: run.advance.generalRateBp,
      rules: [],
      advanceAccountId: run.advance.advanceAccountId,
      bankAccountId,
      excessConfirmed: true,
      zeroConfirmed: false,
      monthConfirmed: true
    }
  });
  if (cut.status() !== 200) throw new Error(`advance cut answered ${cut.status()}: ${await cut.text()}`);
  const saved = (await cut.json()) as RunJson;
  const seal = await page.request.post(`/api/v1/payroll/runs/${run.id}/load-confirmation`, {
    headers: await headers(page, { 'If-Match': `"${saved.version}"` })
  });
  if (seal.status() !== 200) throw new Error(`load confirmation answered ${seal.status()}: ${await seal.text()}`);
  return (await seal.json()) as RunJson;
}

/**
 * The advance of the fortnight [periodId] through its flow up to `APROBADA` over the API (T-PRL P2, UC-PRL-017): its cut set and its load
 * sealed by human resources (RUN-2) before the same person submits it, reviewed by the accountant, authorized by the finance manager. An
 * advance is never closed.
 */
export async function approvedAdvance(people: { hr: Page; contador: Page; finance: Page }, periodId: string): Promise<RunJson> {
  let run = await prepareRun(people.hr, periodId, 'MENSUAL_ANTICIPO', 'ANTICIPO');
  run = await sealedAdvance(people.hr, run, await advanceBankId(people.finance));
  run = await runStep(people.hr, run, 'submit');
  run = await runStep(people.contador, run, 'review');
  return runStep(people.finance, run, 'approve');
}

/** The kinds of personnel movement a fortnight's control answers for, in the order the API lists them (UC-PRL-109). */
const CONTROL_KINDS = ['ALTA', 'BAJA', 'SUSPENSION'] as const;

/** A fortnight's "Control de personal" as the specs read it (UC-PRL-109): the fields the helper uses. */
export interface PersonnelControlJson {
  declarations: { kind: string; standing: 'NONE' | 'CURRENT' | 'STALE'; answer: boolean | null; seen: string; drafts: number }[];
  movements: { kind: string; number: string; employeeCode: string }[];
  pendingChanges: { number: string; employeeCode: string }[];
  rosterFingerprint: string;
  confirmation: { current: boolean } | null;
  ready: boolean;
  gate: { reason: string | null; kinds: string[] };
}

/** What the control's endpoints answer when they refuse: the API's code and params, in the thrown message. */
async function controlAnswer(step: string, answer: APIResponse): Promise<PersonnelControlJson> {
  if (answer.status() !== 200) {
    let detail = await answer.text();
    try {
      const { code, params } = JSON.parse(detail) as { code?: string; params?: unknown };
      detail = `${code ?? '?'} ${JSON.stringify(params ?? {})}`;
    } catch {
      // not JSON: the text stands
    }
    throw new Error(`personnel control, ${step}, answered ${answer.status()}: ${detail}`);
  }
  return (await answer.json()) as PersonnelControlJson;
}

/**
 * The fortnight's "Control de personal" declared and confirmed over the API as [hr]'s user (`payroll.employee`; UC-PRL-109..111, BR-PRL-076),
 * which a run of an ordinary or an advance kind needs before it is prepared, recomputed, sent or decided. Each kind is answered
 * truthfully ("Sí" when the control lists movements of the kind, "No" when it lists none) on the fingerprint just read, then the
 * roster is confirmed on the one the last answer returned. Nothing is written when the control is confirmed and still current. A
 * leftover draft or pending file change makes it throw with the API's `PRL_PERSONNEL_NOT_CONFIRMED` code and params: it is pollution a spec
 * left behind, never to be hidden. Call it again after a movement, a file change or a document changed the fortnight (the roster
 * changes) and before the run is recomputed: [hr] becomes a maker of the run, so it is the one who prepares it, never an approver.
 */
export async function confirmControl(
  hr: Page,
  periodId: string,
  frequency: 'MENSUAL' | 'QUINCENAL' | 'MENSUAL_ANTICIPO'
): Promise<PersonnelControlJson> {
  const base = `/api/v1/payroll/periods/${periodId}/personnel-control`;
  let control = await controlAnswer('read', await hr.request.get(`${base}?frequency=${frequency}`));
  if (control.gate.reason === null) return control;
  for (const kind of CONTROL_KINDS) {
    const declaration = control.declarations.find((item) => item.kind === kind);
    if (!declaration) throw new Error(`personnel control lists no declaration of ${kind}`);
    const answer = control.movements.some((movement) => movement.kind === kind);
    control = await controlAnswer(
      `declaration of ${kind}`,
      await hr.request.put(`${base}/declarations/${kind}`, {
        headers: await headers(hr),
        data: { frequency, answer, seen: declaration.seen }
      })
    );
  }
  return controlAnswer(
    'confirmation',
    await hr.request.post(`${base}/confirm`, { headers: await headers(hr), data: { frequency, seen: control.rosterFingerprint } })
  );
}

/**
 * Prepares a run of [periodId] as human resources, over the API (UC-PRL-017): an ordinary one unless [kind] says otherwise. The
 * period's personnel control is declared and confirmed first (`confirmControl`, BR-PRL-076).
 */
export async function prepareRun(
  hr: Page,
  periodId: string,
  frequency: 'MENSUAL' | 'QUINCENAL' | 'MENSUAL_ANTICIPO' = 'MENSUAL',
  kind: 'ORDINARIA' | 'ANTICIPO' = 'ORDINARIA'
): Promise<RunJson> {
  await confirmControl(hr, periodId, frequency);
  const answer = await hr.request.post('/api/v1/payroll/runs', {
    headers: await headers(hr, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { periodId, kind, frequency }
  });
  if (answer.status() !== 201) throw new Error(`run answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as RunJson;
}

/**
 * The run through its whole flow up to `APROBADA` over the API (RUN-1): submitted by human resources, reviewed by the accountant,
 * authorized by the finance manager, which opens its first lot. Nothing is closed (V338:Q5); the lot is paid by treasury.
 */
export async function approvedRun(
  people: { hr: Page; contador: Page; finance: Page },
  periodId: string,
  frequency: 'MENSUAL' | 'QUINCENAL' = 'MENSUAL'
): Promise<RunJson> {
  let run = await prepareRun(people.hr, periodId, frequency);
  run = await runStep(people.hr, run, 'submit');
  run = await runStep(people.contador, run, 'review');
  return runStep(people.finance, run, 'approve');
}

/**
 * Pays [lotId] of [runId] as [treasury]'s user over the API (UC-PRL-026): one transfer reference and a cheque for each employee in
 * [cheques] (labour-file id, number). The date is today in Guatemala.
 */
export async function payLot(
  treasury: Page,
  runId: string,
  lotId: string,
  bankAccountId: string,
  options: { reference?: string | null; cheques?: { employeeId: string; number: string }[] } = {}
): Promise<void> {
  const date = new Date(Date.now() - 6 * 3_600_000).toISOString().slice(0, 10);
  const answer = await treasury.request.post(`/api/v1/payroll/runs/${runId}/payment`, {
    headers: await headers(treasury, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { bankAccountId, date, lotId, transferReference: options.reference ?? null, cheques: options.cheques ?? [] }
  });
  if (answer.status() !== 201) throw new Error(`lot payment answered ${answer.status()}: ${await answer.text()}`);
}

/** The run as [page]'s user reads it. */
export async function readRun(page: Page, id: string): Promise<RunJson> {
  return (await (await page.request.get(`/api/v1/payroll/runs/${id}`)).json()) as RunJson;
}

/**
 * Puts a run back as the specs found the company: the payment of each paid lot is voided by the finance manager (not its recorder),
 * the last lot first (UC-PRL-029, `PRL_LOT_LATER_EXISTS`), then the run, by the finance manager as well (not its preparer,
 * BR-PRL-032), with a reason, which drops its unpaid lots; a run still in its flow is returned by who holds its step (UC-PRL-023)
 * and discarded by its preparer.
 */
export async function undoRun(people: { hr: Page; contador: Page; finance: Page }, id: string): Promise<void> {
  let run = await readRun(people.finance, id);
  if (run.status === 'PAGADA' || run.status === 'APROBADA') {
    for (const lot of [...run.lots].reverse().filter((item) => item.status === 'PAGADO' && item.amount > 0)) {
      const voided = await people.finance.request.post(`/api/v1/payroll/runs/${id}/payment/void?lotId=${lot.id}`, {
        headers: await headers(people.finance, { 'If-Match': `"${run.version}"` }),
        data: { reason: 'Prueba e2e' }
      });
      if (voided.status() !== 200) throw new Error(`payment void answered ${voided.status()}: ${await voided.text()}`);
      run = await readRun(people.finance, id);
    }
  }
  if (run.status === 'APROBADA' || run.status === 'CERRADA') {
    await runStep(people.finance, run, 'void', { reason: 'Prueba e2e' });
  } else if (run.status === 'EN_REVISION' || run.status === 'VALIDADA') {
    await runStep(run.status === 'VALIDADA' ? people.finance : people.contador, run, 'reject', { reason: 'Prueba e2e' });
    await runStep(people.hr, await readRun(people.hr, id), 'discard');
  } else if (run.status === 'BORRADOR') {
    await runStep(people.hr, run, 'discard');
  }
}

// ---- T-PRL P4: benefit accounts, openings and cash applications (UC-PRL-060..073) ---------------------------------------------------

/** An opening balance as the API answers it (UC-PRL-061). */
export interface BenefitOpeningJson {
  id: string;
  benefit: string;
  cycleStart: string;
  amount: number;
  status: 'PENDIENTE' | 'APROBADO' | 'RECHAZADO';
  recordedBy: string;
  version: number;
}

/** A cash application as the API answers it (UC-PRL-067). */
export interface BenefitApplicationJson {
  id: string;
  benefit: string;
  amount: number;
  status: 'PENDIENTE' | 'AUTORIZADA' | 'PAGADA' | 'RECHAZADA' | 'ANULADA';
  proposedBy: string;
  approvedBy: string | null;
  version: number;
}

/** Records an opening balance as [page]'s user (`payroll.employee`, UC-PRL-061). */
export async function recordOpening(page: Page, fileId: string, data: Record<string, unknown>): Promise<BenefitOpeningJson> {
  const answer = await page.request.post(`/api/v1/payroll/employees/${fileId}/benefit-openings`, {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { days: null, reference: 'Saldo e2e', ...data }
  });
  if (answer.status() !== 201) throw new Error(`opening answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as BenefitOpeningJson;
}

/** Approves an opening as [page]'s user (`payroll_change.approve`, not its recorder, UC-PRL-062). */
export async function approveOpening(page: Page, opening: BenefitOpeningJson): Promise<BenefitOpeningJson> {
  const answer = await page.request.post(`/api/v1/payroll/benefit-openings/${opening.id}/approve`, {
    headers: await headers(page, { 'If-Match': `"${opening.version}"` })
  });
  if (answer.status() !== 200) throw new Error(`opening approval answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as BenefitOpeningJson;
}

/** Requests a cash application as [page]'s user (`payroll.employee`, UC-PRL-067). */
export async function requestApplication(page: Page, fileId: string, data: Record<string, unknown>): Promise<BenefitApplicationJson> {
  const answer = await page.request.post(`/api/v1/payroll/employees/${fileId}/benefit-applications`, {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { reference: 'Solicitud e2e', ...data }
  });
  if (answer.status() !== 201) throw new Error(`application answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as BenefitApplicationJson;
}

/** Approves an application as [page]'s user (`payroll_change.approve`, not its requester, UC-PRL-069). */
export async function approveApplication(page: Page, application: BenefitApplicationJson): Promise<BenefitApplicationJson> {
  const answer = await page.request.post(`/api/v1/payroll/benefit-applications/${application.id}/approve`, {
    headers: await headers(page, { 'If-Match': `"${application.version}"` })
  });
  if (answer.status() !== 200) throw new Error(`application approval answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as BenefitApplicationJson;
}

/** The applications of a file, as [page]'s user reads them (`payroll.read`, UC-PRL-068). */
export async function applicationsOf(page: Page, fileId: string): Promise<BenefitApplicationJson[]> {
  const answer = await page.request.get(`/api/v1/payroll/benefit-applications?employeeId=${fileId}&size=100`);
  return ((await answer.json()) as { items: BenefitApplicationJson[] }).items;
}

/** The openings of a file, as [page]'s user reads them (`payroll.read`, UC-PRL-073). */
export async function openingsOf(page: Page, fileId: string): Promise<BenefitOpeningJson[]> {
  const answer = await page.request.get(`/api/v1/payroll/benefit-openings?employeeId=${fileId}&size=100`);
  return ((await answer.json()) as { items: BenefitOpeningJson[] }).items;
}

/** Pays an authorised application by cheque as [page]'s user (`payroll.pay`, neither requester nor approver, UC-PRL-071). */
export async function payApplication(page: Page, application: BenefitApplicationJson, date: string): Promise<BenefitApplicationJson> {
  const banks = (await (await page.request.get('/api/v1/bank-accounts?active=true&size=200')).json()) as {
    items: { id: string; name: string }[];
  };
  const bank = banks.items.find((item) => item.name.includes('BAC Monetaria quetzales'));
  if (!bank) throw new Error('no BAC account');
  const answer = await page.request.post(`/api/v1/payroll/benefit-applications/${application.id}/payment`, {
    headers: await headers(page, { 'Idempotency-Key': crypto.randomUUID() }),
    data: { bankAccountId: bank.id, date, method: 'CHEQUE', reference: String(Date.now()) }
  });
  if (answer.status() !== 201 && answer.status() !== 200) throw new Error(`payment answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as BenefitApplicationJson;
}

/** Voids a paid application as [page]'s user (`payroll.void`, not the payer, UC-PRL-072). */
export async function voidApplication(page: Page, application: BenefitApplicationJson): Promise<BenefitApplicationJson> {
  const answer = await page.request.post(`/api/v1/payroll/benefit-applications/${application.id}/void`, {
    headers: await headers(page, { 'If-Match': `"${application.version}"` }),
    data: { reason: 'Prueba e2e' }
  });
  if (answer.status() !== 200) throw new Error(`void answered ${answer.status()}: ${await answer.text()}`);
  return (await answer.json()) as BenefitApplicationJson;
}

/**
 * Lets nothing of a file's benefit accounts wait or stand: a pending application is rejected and a paid one voided by [finance]
 * (not the people who requested and paid them in the specs), and a pending opening is rejected, so the demo's queues are as the spec
 * found them. A refusal is let go (the paper stays for the person who wrote it).
 */
export async function clearBenefits(finance: Page, fileId: string): Promise<void> {
  for (const application of await applicationsOf(finance, fileId)) {
    if (application.status === 'PENDIENTE' || application.status === 'AUTORIZADA') {
      await finance.request.post(`/api/v1/payroll/benefit-applications/${application.id}/reject`, {
        headers: await headers(finance, { 'If-Match': `"${application.version}"` }),
        data: { reason: 'Prueba e2e' }
      });
    } else if (application.status === 'PAGADA') {
      await finance.request.post(`/api/v1/payroll/benefit-applications/${application.id}/void`, {
        headers: await headers(finance, { 'If-Match': `"${application.version}"` }),
        data: { reason: 'Prueba e2e' }
      });
    }
  }
  for (const opening of await openingsOf(finance, fileId)) {
    if (opening.status !== 'PENDIENTE') continue;
    await finance.request.post(`/api/v1/payroll/benefit-openings/${opening.id}/reject`, {
      headers: await headers(finance, { 'If-Match': `"${opening.version}"` }),
      data: { reason: 'Prueba e2e' }
    });
  }
}
