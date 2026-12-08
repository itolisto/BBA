import type { CustomerBatchMember, CustomerBatchResponse, CustomerBatchRowRequest } from '@bba/api';
import { type StatusTone, decimalToCents, detectDelimiter, parseCsv } from '@bba/ui';

/** A roster holds 1 to 500 rows (BR-CLI-014, UC-CLI-010). */
export const MAX_ROWS = 500;

/** The batch's label (UC-CLI-010 E2): 1 to 120 characters, one line. */
export const LABEL_LENGTH = 120;

/** The reject's reason (UC-CLI-018 E5). */
export const REASON_LENGTH = 500;

/** The columns of the roster CSV by header name (UC-CLI-010 step 1); the first three are required. */
export const ROSTER_COLUMNS = [
  'codigo_empleado',
  'nombre',
  'documento',
  'tipo_documento',
  'verificado',
  'limite_credito',
  'dias_credito'
] as const;
export type RosterColumn = (typeof ROSTER_COLUMNS)[number];
const REQUIRED_COLUMNS: readonly RosterColumn[] = ['codigo_empleado', 'nombre', 'documento'];

/** "Descargar plantilla": the header and one invented row (never a real person, BR-CLI-014). */
export const ROSTER_TEMPLATE =
  'codigo_empleado,nombre,tipo_documento,documento,verificado,limite_credito,dias_credito\r\n' +
  'E-0001,Nombre Apellido Ejemplo,CUI,0000000000101,SI,1500.00,30\r\n';

/** A problem of one cell, said on its row before anything is sent; the server's refusals come back by field. */
export interface RosterIssue {
  readonly column: RosterColumn;
  readonly code: 'REQUIRED' | 'INVALID_FORMAT';
}

/** One row of the file as read: its line in the file, the request it becomes and its problems. */
export interface RosterRow {
  readonly line: number;
  readonly request: CustomerBatchRowRequest;
  readonly issues: readonly RosterIssue[];
}

export type RosterFile =
  | { readonly kind: 'empty' }
  | { readonly kind: 'missing'; readonly columns: readonly RosterColumn[] }
  | { readonly kind: 'tooMany'; readonly rows: number }
  | { readonly kind: 'rows'; readonly rows: readonly RosterRow[] };

/** A header cell as a column name: lower case, no accents, spaces as underscores. */
function fold(text: string): string {
  return text.trim().toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').replace(/\s+/g, '_');
}

/**
 * The roster read in the browser (UC-CLI-010 step 1): its columns by header name, each row's cells as the request's fields
 * (`tipo_documento` `CUI` or else `NIT`; `verificado` `SI`; the limit in Q with "." for the decimals, the days whole). The server
 * checks the rest (BR-CLI-002, BR-CLI-003, BR-CLI-013) and its refusals are shown on their rows. Nothing is uploaded.
 */
export function readRosterCsv(text: string): RosterFile {
  const cells = parseCsv(text, detectDelimiter(text)).filter((line) => line.some((cell) => cell.trim() !== ''));
  if (cells.length === 0) return { kind: 'empty' };
  const header = cells[0].map(fold);
  const index = new Map<RosterColumn, number>();
  for (const column of ROSTER_COLUMNS) {
    const at = header.indexOf(column);
    if (at >= 0) index.set(column, at);
  }
  const missing = REQUIRED_COLUMNS.filter((column) => !index.has(column));
  if (missing.length > 0) return { kind: 'missing', columns: missing };
  const body = cells.slice(1);
  if (body.length === 0) return { kind: 'empty' };
  if (body.length > MAX_ROWS) return { kind: 'tooMany', rows: body.length };
  return {
    kind: 'rows',
    rows: body.map((line, i) => readRow(i + 2, (column) => (index.has(column) ? (line[index.get(column)!] ?? '').trim() : '')))
  };
}

function readRow(line: number, cell: (column: RosterColumn) => string): RosterRow {
  const issues: RosterIssue[] = [];
  for (const column of REQUIRED_COLUMNS) if (cell(column) === '') issues.push({ column, code: 'REQUIRED' });
  const request: CustomerBatchRowRequest = {
    employeeCode: cell('codigo_empleado'),
    legalName: cell('nombre'),
    idKind: cell('tipo_documento').toUpperCase() === 'CUI' ? 'CUI' : 'NIT',
    nit: cell('documento'),
    fiscalVerified: ['SI', 'SÍ', 'S', 'TRUE', '1'].includes(cell('verificado').toUpperCase())
  };
  const limit = cell('limite_credito');
  if (limit !== '') {
    const cents = decimalToCents(limit, '.');
    if (cents === undefined || cents === null || cents < 0) issues.push({ column: 'limite_credito', code: 'INVALID_FORMAT' });
    else if (cents > 0) request.creditLimit = cents;
  }
  const days = cell('dias_credito');
  if (days !== '') {
    if (!/^\d{1,3}$/.test(days)) issues.push({ column: 'dias_credito', code: 'INVALID_FORMAT' });
    else if (Number(days) > 0) request.creditDays = Number(days);
  }
  return { line, request, issues };
}

/** The server's field errors (`rows[n].field`) by the row's index among the rows sent. */
export function rowErrors(fieldErrors: readonly { field: string; code: string }[]): Map<number, { field: string; code: string }[]> {
  const byRow = new Map<number, { field: string; code: string }[]>();
  for (const error of fieldErrors) {
    const match = /^rows\[(\d+)\]\.(.+)$/.exec(error.field);
    if (!match) continue;
    const index = Number(match[1]);
    byRow.set(index, [...(byRow.get(index) ?? []), { field: match[2], code: error.code }]);
  }
  return byRow;
}

/** The `If-Match` of UC-CLI-012, UC-CLI-017 and UC-CLI-018: the batch's read token, the sum of its members' versions (UC-CLI-016). */
export function batchToken(members: readonly CustomerBatchMember[]): string {
  return `"${members.reduce((sum, member) => sum + member.version, 0)}"`;
}

/** The batch's state, derived from its members (UC-CLI-011, UC-CLI-016): what waits, else done. */
export type BatchState = 'VALIDATION' | 'APPROVAL' | 'DONE';

export function batchState(batch: CustomerBatchResponse): BatchState {
  if (batch.atValidation > 0) return 'VALIDATION';
  if (batch.atApproval > 0) return 'APPROVAL';
  return 'DONE';
}

/** The tone of a batch's state: waiting is a warning, done is done. */
export const BATCH_STATE_TONE: Readonly<Record<BatchState, StatusTone>> = {
  VALIDATION: 'warning',
  APPROVAL: 'warning',
  DONE: 'success'
};
