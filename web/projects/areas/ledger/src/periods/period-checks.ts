import type { PeriodCheckItem, PeriodResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/**
 * The close checks the web names (UC-PER-006, "The close checks" of UseCase-PER.md). A code not listed here (a module merged after
 * this screen) is shown as its raw code, as any unknown enum value.
 */
const KNOWN_CHECKS = new Set([
  'SAL_SALES_FEL_WAITING',
  'POS_CLOSES_IN_REVIEW',
  'POS_SESSIONS_OPEN',
  'TRE_RECONCILIATIONS_OPEN',
  'JRN_BALANCE_DIFFERENCES',
  'PUR_INVOICES_WAITING',
  'AST_DEPRECIATION_MISSING',
  'POS_DEPOSITS_IN_TRANSIT',
  'PRL_PERIODS_UNPAID',
  'PRL_RUNS_UNPAID',
  'PER_YEAR_CLOSE_MISSING',
  'ASO_MOVEMENTS_UNPOSTED'
]);

export function isKnownCheck(code: string): boolean {
  return KNOWN_CHECKS.has(code);
}

/** "Correcto" (success), "Pendiente" for a failing blocking check (warning), "Aviso" for a failing warning (info). */
export function checkTone(item: Pick<PeriodCheckItem, 'passed' | 'severity'>): StatusTone {
  if (item.passed) return 'success';
  return item.severity === 'BLOCKING' ? 'warning' : 'info';
}

export function checkStateKey(item: Pick<PeriodCheckItem, 'passed' | 'severity'>): string {
  if (item.passed) return 'ledger.periods.checks.passed';
  return item.severity === 'BLOCKING' ? 'ledger.periods.checks.pending' : 'ledger.periods.checks.warning';
}

/** The list a failing check links to, with its filter (UC-PER-006 step 5); null for a code with no list. */
export function checkLink(code: string): { route: string; query: Record<string, string> } | null {
  switch (code) {
    case 'SAL_SALES_FEL_WAITING':
      return { route: '/ventas', query: { fel: 'PENDIENTE' } };
    case 'POS_CLOSES_IN_REVIEW':
      return { route: '/ventas/caja/sesiones', query: { estado: 'EN_REVISION' } };
    case 'POS_SESSIONS_OPEN':
      return { route: '/ventas/caja/sesiones', query: { estado: 'ABIERTA' } };
    case 'TRE_RECONCILIATIONS_OPEN':
      return { route: '/tesoreria/conciliacion', query: { estado: 'ABIERTO' } };
    case 'JRN_BALANCE_DIFFERENCES':
      return { route: '/reportes/centro-de-control', query: {} };
    case 'PUR_INVOICES_WAITING':
      return { route: '/compras/facturas', query: { estado: 'PENDIENTE_AUTORIZACION' } };
    // Slice 13a's merge (19a stage 5): "Depreciación" lists the months waiting (UC-AST-008, `fixed_asset.read`).
    case 'AST_DEPRECIATION_MISSING':
      return { route: '/activos-fijos/depreciacion', query: {} };
    // Slice 14e (BR-PER-008, a warning): "Depósitos en tránsito" lists them oldest first (UC-POS-023).
    case 'POS_DEPOSITS_IN_TRANSIT':
      return { route: '/tesoreria/depositos-en-transito', query: {} };
    // Slice 22 (BR-PER-012, December only): the closing entry of the year (UC-PER-010).
    case 'PER_YEAR_CLOSE_MISSING':
      return { route: '/contabilidad/cierre-del-ejercicio', query: {} };
    // Slice 20d (BR-PRL-037): the payroll's runs list the periods and runs the month still holds.
    case 'PRL_PERIODS_UNPAID':
    case 'PRL_RUNS_UNPAID':
      return { route: '/nomina/planillas', query: {} };
    // T-ASOC S6 (BR-ASO-029, a blocking check of the association only): "Integración contable" lists the movements still to post.
    case 'ASO_MOVEMENTS_UNPOSTED':
      return { route: '/asociacion/integracion-contable', query: {} };
    default:
      return null;
  }
}

/**
 * The last day an approved reopening keeps the month open: `reopenUntil` is the start of the 8th day in Guatemala (BR-PER-009), so
 * the day before it, as ISO.
 */
export function lastOpenDay(reopenUntil: string): string {
  const lastInstant = new Date(Date.parse(reopenUntil) - 1);
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Guatemala', year: 'numeric', month: '2-digit', day: '2-digit' }).format(
    lastInstant
  );
}

/** The last day an approval given on [today] (ISO, Guatemala) keeps the month open: the 7th day counting today. */
export function reopenLastDay(today: string): string {
  const [year, month, day] = today.split('-').map(Number);
  const last = new Date(Date.UTC(year, month - 1, day + 6));
  return last.toISOString().slice(0, 10);
}

/** Whether [period] has a reopening request the signed-in person may decide: pending, and not their own (BR-APR-002). */
export function canDecide(period: Pick<PeriodResponse, 'pendingReopen'>, me: string | null | undefined): boolean {
  return !!period.pendingReopen && !!me && period.pendingReopen.requestedBy !== me;
}

/** The checks as the dialog lists them: the ones that block the close first, then the warnings, the correct ones last (GAP-LED-01). */
export function sortChecks<T extends Pick<PeriodCheckItem, 'passed' | 'severity'>>(items: readonly T[]): T[] {
  const rank = (item: T): number => (item.passed ? 2 : item.severity === 'BLOCKING' ? 0 : 1);
  return [...items].sort((a, b) => rank(a) - rank(b));
}
