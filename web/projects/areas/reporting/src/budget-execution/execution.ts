import type { BudgetFigures } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/** UC-REP-016's four views, each with the word its tab carries in the address (`?vista=celdas`). */
export const VIEWS = [
  { key: 'GROUPS', param: 'grupos' },
  { key: 'CELLS', param: 'celdas' },
  { key: 'ALERTS', param: 'alertas' },
  { key: 'HISTORY', param: 'anterior' }
] as const;
export type ExecutionView = (typeof VIEWS)[number]['key'];

/** BR-REP-028's groups: the five sections of the income statement, then the balance sheet's three. */
export const GROUPS = [
  'NET_SALES',
  'COST_OF_SALES',
  'OPERATING_EXPENSES',
  'OTHER_INCOME',
  'FINANCIAL_ITEMS',
  'ASSET',
  'LIABILITY',
  'EQUITY'
] as const;

export type BudgetState = NonNullable<BudgetFigures['state']>;
/** BR-REP-028's states in the order the rule tests them. */
export const STATES: readonly BudgetState[] = ['SIN_PRESUPUESTO', 'SOBREGIRADO', 'SIN_ASIGNACION', 'AGOTADO', 'ALERTA', 'DISPONIBLE'];

/** The tone of a state in the status tone table (components.md): the words always say it, the colour only supports them. */
export const STATE_TONES: Readonly<Record<BudgetState, StatusTone>> = {
  SIN_PRESUPUESTO: 'danger',
  SOBREGIRADO: 'danger',
  SIN_ASIGNACION: 'neutral',
  AGOTADO: 'warning',
  ALERTA: 'warning',
  DISPONIBLE: 'success'
};

/** The view an address names; the groups when it names none or an unknown one. */
export function viewOf(param: string | null | undefined): ExecutionView {
  return VIEWS.find((view) => view.param === param)?.key ?? 'GROUPS';
}

export function viewParam(view: ExecutionView): string {
  return VIEWS.find((v) => v.key === view)!.param;
}

/** The filters of the address: a cost centre or a business line by id or `none` ("Sin asignar"), a group, an account by id. */
export interface ExecutionFilters {
  readonly centro: string | null | undefined;
  readonly linea: string | null | undefined;
  readonly grupo: string | null | undefined;
  readonly cuenta: string | null | undefined;
}

export const NONE = 'none';
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const dimension = (value: string | null | undefined): string | undefined =>
  value === NONE || (value && UUID.test(value)) ? value : undefined;

/** The API's query of the report: only filters the API accepts go (an address with a made-up id is read as no filter). */
export function executionQuery(
  year: number,
  fromMonth: number,
  toMonth: number,
  view: ExecutionView,
  filters: ExecutionFilters
): Record<string, string | number> {
  const query: Record<string, string | number> = { year, fromMonth, toMonth, view };
  const costCenter = dimension(filters.centro);
  const businessLine = dimension(filters.linea);
  if (costCenter) query['costCenterId'] = costCenter;
  if (businessLine) query['businessLineId'] = businessLine;
  if (filters.grupo && (GROUPS as readonly string[]).includes(filters.grupo)) query['group'] = filters.grupo;
  if (filters.cuenta && UUID.test(filters.cuenta)) query['accountId'] = filters.cuenta;
  return query;
}

/** Rows in runs of one group, in the order they come (the API sends them by group). */
export function runsOf<T extends { readonly group: string }>(rows: readonly T[]): { group: string; rows: T[] }[] {
  const runs: { group: string; rows: T[] }[] = [];
  for (const row of rows) {
    const last = runs.at(-1);
    if (last?.group === row.group) last.rows.push(row);
    else runs.push({ group: row.group, rows: [row] });
  }
  return runs;
}
