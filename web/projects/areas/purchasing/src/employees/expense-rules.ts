import type {
  EmployeeAdvanceRequest,
  EmployeeAdvanceResponse,
  EmployeePaymentRequest,
  EmployeePaymentResponse,
  ExpenseReportLineRequest,
  ExpenseReportRequest,
  ExpenseReportResponse
} from '@bba/api';
import type { StatusTone } from '@bba/ui';
import { type DocActionState, authorBarred, sortIn, statusesOf } from '../list-rules';
import { dateFilterOf, idFilterOf, orderPageOf, searchOf } from '../order-rules';

/**
 * Slice 14c-2 (UC-PAY-041..048, UC-PAY-060..064, BR-PAY-044, BR-PAY-047): an employee's advance, its payment and the expense report
 * that settles it, as the web reads the URL, builds the bodies and decides which actions to offer. The API decides again on each.
 */
export type ExpenseReportStatus = ExpenseReportResponse['status'];
export type EmployeeAdvanceStatus = EmployeeAdvanceResponse['status'];
export type EmployeePaymentStatus = EmployeePaymentResponse['status'];

export const EXPENSE_REPORT_STATUSES: readonly ExpenseReportStatus[] = ['PENDIENTE_APROBACION', 'CONTABILIZADO', 'RECHAZADO', 'ANULADO'];

export const EXPENSE_REPORT_TONE: Readonly<Record<ExpenseReportStatus, StatusTone>> = {
  PENDIENTE_APROBACION: 'warning',
  CONTABILIZADO: 'success',
  RECHAZADO: 'danger',
  ANULADO: 'neutral'
};

/** UC-PAY-041: `reportDate`, `number` and `total`; the date newest first by default. */
export const EXPENSE_REPORT_SORTS = ['-reportDate', 'reportDate', '-number', 'number', '-total', 'total'] as const;
export const DEFAULT_EXPENSE_REPORT_SORT = '-reportDate';

export const EXPENSE_REASON_LENGTH = 500;
export const MAX_EXPENSE_LINES = 100;
export const MAX_EXPENSE_AMOUNT = 1_000_000_000_000;
export const EXPENSE_DESCRIPTION_LENGTH = 200;
export const EXPENSE_DOCUMENT_REF_LENGTH = 60;
export const EXPENSE_ISSUER_LENGTH = 200;
export const FIRST_EMPLOYEE_DATE = '2026-01-01';

/** The list's state as the URL holds it (`?estado=&anticipo=&desde=&hasta=&q=&orden=&pagina=`). */
export interface ExpenseReportListUrl {
  readonly estado?: string;
  readonly anticipo?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface ExpenseReportQuery {
  status?: ExpenseReportStatus[];
  advanceId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

/** The query for the URL's state; a malformed value is left out, an inverted range keeps only its start. */
export function expenseReportListQuery(url: ExpenseReportListUrl, size: number): ExpenseReportQuery {
  const status = statusesOf(EXPENSE_REPORT_STATUSES, url.estado);
  const advance = idFilterOf(url.anticipo);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = searchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(advance ? { advanceId: advance } : {}),
    ...(from ? { from } : {}),
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: sortIn(EXPENSE_REPORT_SORTS, DEFAULT_EXPENSE_REPORT_SORT, url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** A receipt as the form holds it (UC-PAY-043): the texts are trimmed, an empty dimension is not sent. */
export interface DraftReceipt {
  readonly description: string;
  readonly documentRef: string;
  readonly documentDate: string;
  readonly issuerName: string;
  readonly accountId: string | null;
  readonly branchId: string | null;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly projectId: string | null;
  readonly amount: number | null;
}

/** Whether every field a receipt must have is given. */
export function receiptComplete(receipt: DraftReceipt): boolean {
  return (
    receipt.description.trim() !== '' &&
    receipt.documentRef.trim() !== '' &&
    receipt.documentDate !== '' &&
    !!receipt.accountId &&
    !!receipt.branchId &&
    receipt.amount !== null &&
    receipt.amount >= 1
  );
}

/** The receipts' sum, the amount typed counting only (cents). */
export function receiptsTotal(receipts: readonly Pick<DraftReceipt, 'amount'>[]): number {
  return receipts.reduce((sum, receipt) => sum + (receipt.amount !== null && receipt.amount > 0 ? receipt.amount : 0), 0);
}

/**
 * What the receipts leave of the advance's balance (BR-PAY-047): 0 when they spend it whole (the report can be approved), above 0
 * while money is left (invoices that apply the advance, or a refund, must settle it first, `PAY_REPORT_BALANCE_OPEN`), below 0 when
 * the receipts are above it (`PAY_REPORT_ABOVE_BALANCE`).
 */
export function balanceLeft(balance: number, receipts: readonly Pick<DraftReceipt, 'amount'>[]): number {
  return balance - receiptsTotal(receipts);
}

/** UC-PAY-043's body: texts trimmed, the issuer and the empty dimensions left out. */
export function expenseReportBody(advanceId: string, reportDate: string, receipts: readonly DraftReceipt[]): ExpenseReportRequest {
  const lines: ExpenseReportLineRequest[] = receipts.map((receipt) => {
    const issuer = receipt.issuerName.trim();
    return {
      description: receipt.description.trim(),
      documentRef: receipt.documentRef.trim(),
      documentDate: receipt.documentDate,
      ...(issuer ? { issuerName: issuer } : {}),
      accountId: receipt.accountId as string,
      branchId: receipt.branchId as string,
      ...(receipt.costCenterId ? { costCenterId: receipt.costCenterId } : {}),
      ...(receipt.businessLineId ? { businessLineId: receipt.businessLineId } : {}),
      ...(receipt.projectId ? { projectId: receipt.projectId } : {}),
      amount: receipt.amount as number
    };
  });
  return { advanceId, reportDate, lines };
}

/** The earliest date a report may take (UC-PAY-043 E7): the advance's own date, or 2026-01-01. */
export function reportMinDate(advance: Pick<EmployeeAdvanceResponse, 'advanceDate'>): string {
  return advance.advanceDate > FIRST_EMPLOYEE_DATE ? advance.advanceDate : FIRST_EMPLOYEE_DATE;
}

export interface ExpenseReportActions {
  readonly approve: DocActionState;
  readonly reject: DocActionState;
  readonly void: DocActionState;
}

/**
 * UC-PAY-044, UC-PAY-045: "Aprobar" and "Rechazar" on a pending report for who holds `expense_report.approve`, disabled for who
 * submitted it (BR-APR-002); UC-PAY-046: "Anular" on a posted one for who holds `expense_report.void`, disabled for its submitter
 * (BR-APR-007).
 */
export function expenseReportActionsOf(
  report: Pick<ExpenseReportResponse, 'status' | 'submittedBy'>,
  me: string | null,
  can: (permission: string) => boolean
): ExpenseReportActions {
  const decide = authorBarred(report.status === 'PENDIENTE_APROBACION', 'expense_report.approve', report.submittedBy.id, me, can);
  return {
    approve: decide,
    reject: decide,
    void: authorBarred(report.status === 'CONTABILIZADO', 'expense_report.void', report.submittedBy.id, me, can)
  };
}

/** What an employee advance's page offers (UC-PAY-060, UC-PAY-043): to pay while it waits, to settle once paid and with no live report. */
export interface EmployeeAdvanceActions {
  readonly pay: boolean;
  readonly report: boolean;
}

export function employeeAdvanceActionsOf(
  advance: Pick<EmployeeAdvanceResponse, 'status'> & { readonly kind?: string | null },
  liveReports: number,
  can: (permission: string) => boolean
): EmployeeAdvanceActions {
  // A salary advance (BR-PAY-053) is paid by the payment UC-PAY-071 prepared with it and settled by payroll: neither action is its.
  const salary = advance.kind === 'SUELDO';
  return {
    pay: !salary && advance.status === 'PENDIENTE_PAGO' && can('payment.prepare'),
    report: !salary && advance.status === 'PAGADO' && liveReports === 0 && can('expense_report.create')
  };
}

/** The reports of an advance that still stand (pending or posted): one at a time (`PAY_REPORT_ADVANCE_HAS_REPORT`). */
export function liveReportsOf(reports: readonly Pick<ExpenseReportResponse, 'status'>[]): number {
  return reports.filter((report) => report.status === 'PENDIENTE_APROBACION' || report.status === 'CONTABILIZADO').length;
}

/** The dialog's fields of UC-PAY-047, the purpose on one line. */
export interface DraftEmployeeAdvance {
  readonly employeeId: string;
  readonly branchId: string;
  readonly advanceDate: string;
  readonly amount: number;
  readonly purpose: string;
}

export function employeeAdvanceBody(draft: DraftEmployeeAdvance): EmployeeAdvanceRequest {
  return {
    employeeId: draft.employeeId,
    branchId: draft.branchId,
    advanceDate: draft.advanceDate,
    amount: draft.amount,
    purpose: draft.purpose.replace(/\s+/g, ' ').trim()
  };
}

/** The methods an employee is paid by (UC-PAY-060): a cheque, or an electronic one for verified bank details. */
export const EMPLOYEE_PAYMENT_METHODS: readonly EmployeePaymentRequest['method'][] = ['CHEQUE', 'ACH', 'ELECTRONICO'];

/** The header of UC-PAY-060 as the form fills it. */
export interface DraftEmployeePayment {
  readonly employeeId: string;
  /** The advance it pays whole (UC-PAY-060), or none when it only restores a fund. */
  readonly advanceId?: string;
  /** The petty-cash fund it restores for an amount in cents (BR-PAY-048), or none. */
  readonly fund?: { readonly fundId: string; readonly amount: number };
  readonly bankAccountId: string;
  readonly method: EmployeePaymentRequest['method'];
  readonly reference: string;
  readonly paymentDate: string;
  readonly notes: string;
}

/** UC-PAY-060's body: an ACH or electronic payment's empty reference is left out (completed later, BR-PAY-029 as the supplier's). */
export function employeePaymentBody(draft: DraftEmployeePayment): EmployeePaymentRequest {
  const reference = draft.reference.trim();
  const notes = draft.notes.trim();
  return {
    employeeId: draft.employeeId,
    ...(draft.advanceId ? { advanceIds: [draft.advanceId] } : {}),
    ...(draft.fund ? { funds: [{ fundId: draft.fund.fundId, amount: draft.fund.amount }] } : {}),
    bankAccountId: draft.bankAccountId,
    method: draft.method,
    paymentDate: draft.paymentDate,
    ...(reference ? { reference } : {}),
    ...(notes ? { notes } : {})
  };
}

/**
 * UC-PAY-062, UC-PAY-063: "Aprobar" and "Rechazar" on a pending payment for who holds `payment.approve`, disabled for who prepared
 * it (BR-APR-002); UC-PAY-064: "Anular" on a posted one for who holds `payment.void`, disabled for who prepared it (BR-APR-007).
 * Since UC-PAY-069 the answer names its preparer (`preparedBy`). A restoring payment's approval is also refused to the fund's
 * custodian (`PAY_FUND_CUSTODIAN_APPROVAL`, BR-PAY-048): the API says it in the dialog.
 */
export interface EmployeePaymentActions {
  readonly approve: DocActionState;
  readonly reject: DocActionState;
  readonly void: DocActionState;
}

export function employeePaymentActionsOf(
  payment: Pick<EmployeePaymentResponse, 'status' | 'preparedBy'>,
  me: string | null,
  can: (permission: string) => boolean
): EmployeePaymentActions {
  const decide = authorBarred(payment.status === 'PENDIENTE_APROBACION', 'payment.approve', payment.preparedBy.id, me, can);
  return {
    approve: decide,
    reject: decide,
    void: authorBarred(payment.status === 'CONTABILIZADO', 'payment.void', payment.preparedBy.id, me, can)
  };
}

export const EMPLOYEE_ADVANCE_STATUSES: readonly EmployeeAdvanceStatus[] = ['PENDIENTE_PAGO', 'PAGADO', 'LIQUIDADO', 'CANCELADO'];

export const EMPLOYEE_ADVANCE_TONE: Readonly<Record<EmployeeAdvanceStatus, StatusTone>> = {
  PENDIENTE_PAGO: 'warning',
  PAGADO: 'info',
  LIQUIDADO: 'success',
  CANCELADO: 'neutral'
};

/** UC-PAY-068: `advanceDate`, `number` and `amount`; the date newest first by default. */
export const EMPLOYEE_ADVANCE_SORTS = ['-advanceDate', 'advanceDate', '-number', 'number', '-amount', 'amount'] as const;
export const DEFAULT_EMPLOYEE_ADVANCE_SORT = '-advanceDate';

export const EMPLOYEE_PAYMENT_STATUSES: readonly EmployeePaymentStatus[] = [
  'PENDIENTE_APROBACION',
  'CONTABILIZADO',
  'RECHAZADO',
  'ANULADO'
];

export const EMPLOYEE_PAYMENT_TONE: Readonly<Record<EmployeePaymentStatus, StatusTone>> = {
  PENDIENTE_APROBACION: 'warning',
  CONTABILIZADO: 'success',
  RECHAZADO: 'danger',
  ANULADO: 'neutral'
};

/** UC-PAY-069: `paymentDate`, `number` and `bankAmount`; the date newest first by default. */
export const EMPLOYEE_PAYMENT_SORTS = ['-paymentDate', 'paymentDate', '-number', 'number', '-bankAmount', 'bankAmount'] as const;
export const DEFAULT_EMPLOYEE_PAYMENT_SORT = '-paymentDate';

/** The state of the two lists as the URL holds it (`?estado=&empleado=&desde=&hasta=&q=&orden=&pagina=`). */
export interface EmployeeListUrl {
  readonly estado?: string;
  readonly empleado?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface EmployeeListQuery<S extends string> {
  status?: S[];
  employeeId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

function employeeListQuery<S extends string>(
  all: readonly S[],
  sorts: readonly string[],
  fallback: string,
  url: EmployeeListUrl,
  size: number
): EmployeeListQuery<S> {
  const status = statusesOf(all, url.estado);
  const employee = idFilterOf(url.empleado);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = searchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(employee ? { employeeId: employee } : {}),
    ...(from ? { from } : {}),
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: sortIn(sorts, fallback, url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** UC-PAY-068's query for the URL's state; a malformed value is left out, an inverted range keeps only its start. */
export function employeeAdvanceListQuery(url: EmployeeListUrl, size: number): EmployeeListQuery<EmployeeAdvanceStatus> {
  return employeeListQuery(EMPLOYEE_ADVANCE_STATUSES, EMPLOYEE_ADVANCE_SORTS, DEFAULT_EMPLOYEE_ADVANCE_SORT, url, size);
}

/** UC-PAY-069's query for the URL's state, as UC-PAY-068's. */
export function employeePaymentListQuery(url: EmployeeListUrl, size: number): EmployeeListQuery<EmployeePaymentStatus> {
  return employeeListQuery(EMPLOYEE_PAYMENT_STATUSES, EMPLOYEE_PAYMENT_SORTS, DEFAULT_EMPLOYEE_PAYMENT_SORT, url, size);
}
