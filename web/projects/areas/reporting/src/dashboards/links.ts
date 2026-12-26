import type { ApprovalRoundsRow, PendingBatch, PendingLine } from '@bba/api';
import { dayBefore } from './params';

/** A link the web builds from codes (the API sends no route, UC-REP-004 "API Endpoint"): a path and its query. */
export interface ScreenLink {
  readonly route: string;
  readonly query: Readonly<Record<string, string>>;
}

export type PendingKind = PendingLine['kind'];
export type ApprovalSubject = ApprovalRoundsRow['subject'];

const link = (route: string, query: Record<string, string> = {}): ScreenLink => ({ route, query });

/**
 * The list each line of "Por atender" opens (UC-REP-004, "The lines"), with the filter it already reads. `DTE_ALERTS` has no single
 * list: its batches link one by one (`batchLink`) and the older ones through `olderBatchesLink`; its own link is the import list.
 */
export function pendingLink(line: Pick<PendingLine, 'kind' | 'since'>): ScreenLink {
  switch (line.kind) {
    case 'SUPPLIER_VALIDATION':
      return link('/socios/proveedores/aprobaciones/por-revisar');
    case 'SUPPLIER_APPROVAL':
      return link('/socios/proveedores/aprobaciones/por-aprobar');
    case 'CUSTOMER_VALIDATION':
      return link('/socios/clientes/aprobaciones/por-revisar');
    case 'CUSTOMER_APPROVAL':
      return link('/socios/clientes/aprobaciones/por-aprobar');
    case 'PURCHASE_ORDER_REVIEW':
      return link('/compras/ordenes', { bandeja: 'revisar' });
    case 'PURCHASE_ORDER_AUTHORIZATION':
      return link('/compras/ordenes', { bandeja: 'autorizar' });
    case 'PURCHASE_ORDER_REVISION':
      return link('/compras/ordenes', { bandeja: 'revisiones' });
    case 'SUPPLIER_INVOICE_AUTHORIZATION':
      return link('/compras/facturas', { estado: 'PENDIENTE_AUTORIZACION' });
    case 'PAYMENT_APPROVAL':
      return link('/compras/pagos', { estado: 'PENDIENTE_APROBACION' });
    case 'SAT_PAYMENT_APPROVAL':
      return link('/compras/pagos-sat', { estado: 'PENDIENTE_APROBACION' });
    // V344 (UC-SAL-060): the refunds to customers waiting for their approval.
    case 'CUSTOMER_REFUND_APPROVAL':
      return link('/ventas/reembolsos', { estado: 'PENDIENTE' });
    case 'IMPORT_CLOSE_APPROVAL':
      return link('/compras/importaciones', { estado: 'CIERRE_SOLICITADO' });
    // Slice 14d-2 (UC-PAY-057): the regularisation notes waiting for their approval.
    case 'SUPPLIER_REGULARISATION_APPROVAL':
      return link('/compras/regularizaciones', { estado: 'PENDIENTE_APROBACION' });
    case 'EXPENSE_REPORT_APPROVAL':
      return link('/compras/liquidaciones', { estado: 'PENDIENTE_APROBACION' });
    case 'BUDGET_APPROVAL':
      return link('/reportes/presupuestos', { estado: 'EN_APROBACION' });
    // V270 T-BUD B2 (UC-REP-037): the segments sent for approval, in "Aprobación".
    case 'BUDGET_SEGMENT_APPROVAL':
      return link('/reportes/aprobacion-presupuestaria', { estado: 'EN_APROBACION' });
    case 'STOCK_TRANSFER_APPROVAL':
      return link('/inventario/traslados', { estado: 'PENDIENTE' });
    case 'FIXED_ASSET_MOVEMENT_APPROVAL':
      return link('/activos-fijos/movimientos', { estado: 'PENDIENTE' });
    case 'STOCK_ADJUSTMENT_APPROVAL':
      return link('/inventario/ajustes', { estado: 'PENDIENTE' });
    // Slice 20d (UC-PRL-016, UC-PRL-022): the periods to validate; T-PRL P1 (UC-REP-004, BR-PRL-037): the runs to review and to authorize
    // (`VALIDADA`), each on "Elaboración de nómina" filtered on its status; RUN-1: the lots to pay and the held cases have their own pages.
    case 'PAYROLL_NOVELTIES_TO_VALIDATE':
      return link('/nomina/asistencia');
    case 'PAYROLL_RUN_REVIEW':
      return link('/nomina/planillas', { estado: 'EN_REVISION' });
    case 'PAYROLL_RUN_APPROVAL':
      return link('/nomina/planillas', { estado: 'VALIDADA' });
    // T-PRL P3 (UC-REP-004, BR-PRL-042, BR-PRL-047): the pay changes and the staff documents waiting for a second person; since V338 HR-3
    // the file changes too (BR-PRL-077), so the line opens "Cambios de sueldo y prestaciones", which lists the three kinds.
    case 'PAYROLL_CHANGE_APPROVAL':
      return link('/nomina/cambios', { estado: 'PENDIENTE' });
    // T-PRL-RUN RUN-1 (UC-REP-004, BR-PRL-037, BR-PRL-052): "Lotes de nómina" filtered on the lots waiting, and "Casos retenidos".
    case 'PAYROLL_LOT_TO_PAY':
      return link('/nomina/lotes', { estado: 'POR_PAGAR' });
    case 'PAYROLL_HELD_CASE':
      return link('/nomina/casos');
    // T-ASOC S5 (UC-REP-004's revision): the association's six lines. The credits and the releases the person may decide wait in
    // "Autorizaciones de crédito" (`decidir=si` leaves out the rows barred to the person); the orders in Treasury; the lots sent and
    // the cancellations to approve in "Descuentos para RR. HH."; the exceptions in "Excepciones".
    case 'ASOC_CREDIT_APPROVAL':
      return link('/asociacion/autorizaciones', { tipo: 'CREDIT', decidir: 'si' });
    case 'ASOC_RELEASE_SIGNATURE':
      return link('/asociacion/autorizaciones', { tipo: 'RELEASE', decidir: 'si' });
    case 'ASOC_DISBURSEMENT_TO_RECORD':
      return link('/asociacion/desembolsos');
    case 'ASOC_LOT_TO_APPLY':
      return link('/asociacion/descuentos', { estado: 'ENVIADO' });
    case 'ASOC_LOT_CANCEL_APPROVAL':
      return link('/asociacion/descuentos', { cancelacion: 'si' });
    case 'ASOC_EXCEPTION_APPROVAL':
      return link('/asociacion/excepciones', { estado: 'PENDIENTE' });
    case 'CASH_CLOSE_REVIEW':
      return link('/ventas/caja/sesiones', { estado: 'EN_REVISION' });
    case 'BILLING_TO_REVIEW':
      return link('/ventas/facturacion-masiva', { vista: 'pre-facturas', estado: 'BORRADOR' });
    case 'PERIOD_CLOSE_DUE':
      return link('/contabilidad/periodos', line.since ? { anio: line.since.slice(0, 4) } : {});
    case 'PERIOD_REOPEN_APPROVAL':
      return link('/contabilidad/periodos');
    case 'SALE_FEL_PENDING':
      return link('/ventas', { fel: 'PENDIENTE' });
    case 'SALE_FEL_REJECTED':
      return link('/ventas', line.since ? { fel: 'RECHAZADO', desde: line.since } : { fel: 'RECHAZADO' });
    case 'SALE_VOID_PENDING':
      return link('/ventas', { fel: 'ANULACION_PENDIENTE' });
    case 'DTE_ALERTS':
      return link('/integraciones/dte-recibidos');
    case 'LOW_STOCK':
      return link('/inventario/existencias', { bajo: '1' });
  }
}

/** One received DTE batch's rows with an alert (UC-INT-003's filter `?alerta=si`). */
export function batchLink(batch: Pick<PendingBatch, 'id'>): ScreenLink {
  return link(`/integraciones/dte-recibidos/${batch.id}`, { alerta: 'si' });
}

/** The batches imported before the 90-day window (UC-INT-001's list, imported up to the day before `since`). */
export function olderBatchesLink(since: string): ScreenLink {
  return link('/integraciones/dte-recibidos', { hasta: dayBefore(since) });
}

/** The batches of the 90-day window (the control centre's DTE line, which has counts but no batch ids). */
export function windowBatchesLink(since: string): ScreenLink {
  return link('/integraciones/dte-recibidos', { desde: since });
}

/** Whether a line of "Por atender" is shown: only with something to do (UC-REP-004 step 5). */
export function shownLines<T extends Pick<PendingLine, 'count'>>(lines: readonly T[]): T[] {
  return lines.filter((line) => line.count > 0);
}

/** How many wait for another person (segregation keeps them from this one), or null when the line has none to explain. */
export function othersWaiting(line: Pick<PendingLine, 'count' | 'waiting'>): number | null {
  if (line.waiting === null || line.waiting === undefined) return null;
  const others = line.waiting - line.count;
  return others > 0 ? others : null;
}

/**
 * [approvalLink] for a person who may open it, or null (count only). The control centre counts the customers' round for any
 * `customer.read` holder (UC-REP-006), but the customers' approvals tray opens only for `customer.review`, `customer.approve` or
 * `customer.create` (UC-CLI-001 A5), and the customer list filters one status at a time, not both steps of a round: so a person who
 * cannot open the tray sees the count with no link. `reporting` never imports `partners`, so the codes are named here.
 */
export function approvalLinkFor(subject: ApprovalSubject, can: (permission: string) => boolean): ScreenLink | null {
  if (subject === 'CUSTOMER' && !CUSTOMER_TRAY_CODES.some(can)) return null;
  return approvalLink(subject);
}

const CUSTOMER_TRAY_CODES = ['customer.review', 'customer.approve', 'customer.create'];

/**
 * The approval list of each subject the control centre counts (UC-REP-006 "Documentos en espera"). Its count covers both steps of a
 * round, so suppliers and customers open their approvals screen (the "Por revisar" tab first) and purchase orders open both
 * pending statuses at once.
 */
export function approvalLink(subject: ApprovalSubject): ScreenLink {
  switch (subject) {
    case 'SUPPLIER':
      return link('/socios/proveedores/aprobaciones');
    case 'CUSTOMER':
      return link('/socios/clientes/aprobaciones');
    case 'PURCHASE_ORDER':
      return link('/compras/ordenes', { estado: 'PENDIENTE_REVISION,PENDIENTE_AUTORIZACION' });
    case 'PAYMENT':
      return link('/compras/pagos', { estado: 'PENDIENTE_APROBACION' });
    case 'SAT_PAYMENT':
      return link('/compras/pagos-sat', { estado: 'PENDIENTE_APROBACION' });
    case 'SUPPLIER_REGULARISATION':
      return link('/compras/regularizaciones', { estado: 'PENDIENTE_APROBACION' });
    case 'EXPENSE_REPORT':
      return link('/compras/liquidaciones', { estado: 'PENDIENTE_APROBACION' });
    case 'PURCHASE_ORDER_REVISION':
      return link('/compras/ordenes', { bandeja: 'revisiones' });
    case 'SUPPLIER_INVOICE':
      return link('/compras/facturas', { estado: 'PENDIENTE_AUTORIZACION' });
    case 'STOCK_TRANSFER':
      return link('/inventario/traslados', { estado: 'PENDIENTE' });
    case 'PERIOD_REOPEN':
      return link('/contabilidad/periodos');
    case 'YEAR_CLOSE':
      // Slice 22: the closing of a year (the control centre does not count it yet; the periods screen's December check names it).
      return link('/contabilidad/cierre-del-ejercicio');
    case 'FIXED_ASSET_MOVEMENT':
      // Slice 19b: "Traslados y bajas", its tab "Por autorizar".
      return link('/activos-fijos/movimientos', { estado: 'PENDIENTE' });
    case 'BUDGET':
      return link('/reportes/presupuestos', { estado: 'EN_APROBACION' });
    case 'BUDGET_SEGMENT':
      return link('/reportes/aprobacion-presupuestaria', { estado: 'EN_APROBACION' });
    case 'STOCK_ADJUSTMENT':
      return link('/inventario/ajustes', { estado: 'PENDIENTE' });
    // The count covers both steps of the run's round (review and authorization): the tray of the runs waiting for the person.
    case 'PAYROLL':
      return link('/nomina/autorizaciones');
    // T-PRL P3: a pay change's round, in the same tray (with the staff documents, which are not a round).
    case 'PAYROLL_CHANGE':
      return link('/nomina/autorizaciones');
    // T-PRL-RUN RUN-1: a held case's round (the release step), in "Casos retenidos".
    case 'PAYROLL_HELD_CASE':
      return link('/nomina/casos');
    // V338 HR-3 (BR-PRL-077): a file change's round, on "Cambios de sueldo y prestaciones" narrowed to the pending ones.
    case 'PAYROLL_FILE_CHANGE':
      return link('/nomina/cambios', { estado: 'PENDIENTE' });
    // Slice 15c: "Notas de cargo y abono", its tray "Por aprobar".
    case 'CUSTOMER_NOTE':
      return link('/ventas/notas-de-cargo-y-abono', { estado: 'PENDIENTE' });
    // T-REF 5b: "Reembolsos a clientes", the pending ones.
    case 'CUSTOMER_REFUND':
      return link('/ventas/reembolsos', { estado: 'PENDIENTE' });
    case 'IMPORT_CLOSE':
      // Slice 16d: the files whose close waits for another person.
      return link('/compras/importaciones', { estado: 'CIERRE_SOLICITADO' });
    // Slice 15d: "Notas de crédito y débito", its tray "Por autorizar".
    case 'SALE_NOTE':
      return link('/ventas/notas-de-credito-y-debito', { estado: 'PENDIENTE' });
    // V270 build, slice A1: the matrix version in approval, on "Descuentos por planilla" (its tab opens on the version in the works).
    case 'STORE_CREDIT_MATRIX':
      return link('/ventas/descuentos-por-planilla', { vista: 'matriz' });
    // T-ASOC S4 (BR-ASO-017, BR-ASO-020): the credits and the releases wait in "Autorizaciones de crédito", the one list of both kinds.
    case 'ASOC_CREDIT':
      return link('/asociacion/autorizaciones', { tipo: 'CREDIT' });
    case 'ASOC_RELEASE':
      return link('/asociacion/autorizaciones', { tipo: 'RELEASE' });
    // S5: a lot's cancellation waits in "Descuentos para RR. HH.", narrowed to the lots with one asked.
    case 'ASOC_LOT_CANCEL':
      return link('/asociacion/descuentos', { cancelacion: 'si' });
  }
}

/** The bank statements still open (UC-TRE-010 with `estado=ABIERTO`). */
export function openStatementsLink(): ScreenLink {
  return link('/tesoreria/conciliacion', { estado: 'ABIERTO' });
}

/** The periods screen of a year (UC-PER-001), where a period's close is tried and its holds are named. */
export function periodsLink(year: number): ScreenLink {
  return link('/contabilidad/periodos', { anio: String(year) });
}

/** The receivables aging (UC-SAL-006) at a date; today's needs no date. */
export function receivablesLink(asOf: string, today: string): ScreenLink {
  return link('/ventas/cuentas-por-cobrar', asOf === today ? {} : { fecha: asOf });
}

/** The payables aging (UC-PAY-005) at a date; today's needs no date. */
export function payablesLink(asOf: string, today: string): ScreenLink {
  return link('/compras/cuentas-por-pagar', asOf === today ? {} : { fecha: asOf });
}

/** The control centre (UC-REP-006), from the home page's "Ver también" (`report.read`). */
export function controlCentreLink(): ScreenLink {
  return link('/reportes/centro-de-control');
}

/** The income statement (UC-FIN-004) over a board's period: January to the month of the last day falls in, or the one month chosen (BR-REP-024). */
export function incomeStatementLink(year: number, month: number | null, to: string): ScreenLink {
  return link('/reportes/estado-de-resultados', {
    anio: String(year),
    de: String(month ?? 1),
    a: String(month ?? Number(to.slice(5, 7)))
  });
}

/** The other boards, from the home page's "Ver también": the period (`?anio=`, `?mes=`) goes along (BR-REP-024). */
export function boardsLinks(period: { anio: string; mes?: string }): { id: string; route: string; query: Record<string, string> }[] {
  return [
    { id: 'control-panel', route: '/tableros/panel-de-control' },
    { id: 'board', route: '/tableros/junta-directiva' },
    { id: 'management', route: '/tableros/gerencia' },
    { id: 'business-lines', route: '/tableros/lineas-de-negocio' }
  ].map((board) => ({ ...board, query: { ...period } }));
}
