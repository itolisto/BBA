import type { StatusTone } from '@bba/ui';

/** A pay period's kinds (BR-PRL-021) and novelty states (BR-PRL-023). */
export const PERIOD_KINDS = ['Q1', 'Q2', 'MES'] as const;
export type PeriodKind = (typeof PERIOD_KINDS)[number];

export const NOVELTY_STATUSES = ['ABIERTO', 'VALIDADO', 'REABIERTO'] as const;
export type NoveltyStatus = (typeof NOVELTY_STATUSES)[number];

export const NOVELTY_STATUS_TONE: Readonly<Record<NoveltyStatus, StatusTone>> = {
  ABIERTO: 'info',
  VALIDADO: 'success',
  REABIERTO: 'warning'
};

export const NOVELTY_KINDS = ['AUSENCIA_DIAS', 'VACACION_DIAS', 'HORAS_EXTRA', 'HORAS_DOBLES'] as const;
export type NoveltyKind = (typeof NOVELTY_KINDS)[number];

/**
 * UC-PRL-011's limits: rows a request (2 500: a row at its fields' maximums is about 355 bytes), the request's bytes (under the
 * platform's 1 MB body limit, as UC-INT-002's import), hours of a row (thousandths), a text.
 */
export const ATTENDANCE_LIMITS = { rows: 2_500, bytes: 960_000, hours: 24_000, reason: 200 } as const;

/** The bytes of UC-PRL-011's body for [rows], as the browser will send it (UTF-8). */
export function requestBytes(fileName: string, rows: readonly AttendanceRowInput[]): number {
  return new TextEncoder().encode(JSON.stringify({ fileName, fileSha256: '0'.repeat(64), rows })).length;
}

/** One row of UC-PRL-011's body, as the browser reads it from the attendance app's file. */
export interface AttendanceRowInput {
  employeeCode: string;
  customerCode: string;
  contractReference: string;
  postNumber: number;
  date: string;
  start: string | null;
  end: string | null;
  hours: number;
  kind: 'TURNO' | 'RELEVO';
  status: 'PRESENTE' | 'AUSENCIA';
  restDay: boolean;
}

/** A line of the file that cannot be read, by its line number (1 is the header) and the column. */
export interface CsvProblem {
  line: number;
  column: AttendanceColumn;
}

export type AttendanceColumn =
  'employeeCode' | 'customerCode' | 'contractReference' | 'postNumber' | 'date' | 'start' | 'end' | 'hours' | 'kind' | 'status' | 'restDay';

/**
 * The header names each column is read by (folded: lower case, no accents, no spaces or signs), as the SAT import does (d-06 a: the
 * attendance app's layout is not known yet, so the usual Spanish names and the API's own are all taken).
 */
export const COLUMN_ALIASES: Readonly<Record<AttendanceColumn, readonly string[]>> = {
  employeeCode: ['employeecode', 'codigoempleado', 'codigo', 'empleado', 'codempleado'],
  customerCode: ['customercode', 'codigocliente', 'cliente', 'codcliente'],
  contractReference: ['contractreference', 'contrato', 'referencia', 'referenciacontrato'],
  postNumber: ['postnumber', 'puesto', 'linea', 'numeropuesto'],
  date: ['date', 'fecha', 'dia'],
  start: ['start', 'entrada', 'inicio', 'horaentrada'],
  end: ['end', 'salida', 'fin', 'horasalida'],
  hours: ['hours', 'horas'],
  kind: ['kind', 'tipo'],
  status: ['status', 'estado', 'marca'],
  restDay: ['restday', 'descanso', 'diadescanso']
};

const REQUIRED: readonly AttendanceColumn[] = [
  'employeeCode',
  'customerCode',
  'contractReference',
  'postNumber',
  'date',
  'hours',
  'kind',
  'status'
];

/** A header name folded for [COLUMN_ALIASES]. */
export function foldHeader(text: string): string {
  return text
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]/g, '');
}

/** The index of each column in [header], or the required columns missing. */
export function columnsOf(header: readonly string[]): { columns: Partial<Record<AttendanceColumn, number>>; missing: AttendanceColumn[] } {
  const folded = header.map(foldHeader);
  const columns: Partial<Record<AttendanceColumn, number>> = {};
  for (const column of Object.keys(COLUMN_ALIASES) as AttendanceColumn[]) {
    const index = folded.findIndex((name) => COLUMN_ALIASES[column].includes(name));
    if (index >= 0) columns[column] = index;
  }
  return { columns, missing: REQUIRED.filter((column) => columns[column] === undefined) };
}

/** `YYYY-MM-DD` or `DD/MM/YYYY` as ISO, or null. */
export function isoDate(text: string): string | null {
  const iso = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text);
  const local = /^(\d{1,2})\/(\d{1,2})\/(\d{4})$/.exec(text);
  const parts = iso ? [iso[1], iso[2], iso[3]] : local ? [local[3], local[2], local[1]] : null;
  if (!parts) return null;
  const [year, month, day] = parts;
  const value = `${year}-${month.padStart(2, '0')}-${day.padStart(2, '0')}`;
  const parsed = new Date(`${value}T00:00:00Z`);
  return Number.isNaN(parsed.getTime()) || parsed.toISOString().slice(0, 10) !== value ? null : value;
}

/** `H:MM` or `HH:MM` (00:00 to 23:59) as `HH:MM`; empty is null; anything else undefined. */
export function hhmm(text: string): string | null | undefined {
  if (text === '') return null;
  const match = /^([01]?\d|2[0-3]):([0-5]\d)$/.exec(text);
  return match ? `${match[1].padStart(2, '0')}:${match[2]}` : undefined;
}

/** Hours with up to three decimals ("12", "7.5", "7,25") as thousandths, never through a float; null when not such a number. */
export function hoursToThousandths(text: string): number | null {
  const match = /^(\d{1,5})(?:[.,](\d{1,3}))?$/.exec(text);
  if (!match) return null;
  return Number(match[1]) * 1000 + Number((match[2] ?? '').padEnd(3, '0'));
}

const YES = ['si', 'sí', 'true', '1', 'x', 's', 'yes'];
const NO = ['no', 'false', '0', 'n', ''];

/** The file's rows as UC-PRL-011's body rows, or every line and column that cannot be read. Line numbers count the header as 1. */
export function attendanceRows(table: readonly (readonly string[])[]): {
  rows: AttendanceRowInput[];
  /** The file's line of each row (the header is line 1). */
  lines: number[];
  problems: CsvProblem[];
  missing: AttendanceColumn[];
} {
  const [header, ...lines] = table;
  if (!header) return { rows: [], lines: [], problems: [], missing: [...REQUIRED] };
  const { columns, missing } = columnsOf(header);
  if (missing.length > 0) return { rows: [], lines: [], problems: [], missing };
  const rows: AttendanceRowInput[] = [];
  const numbers: number[] = [];
  const problems: CsvProblem[] = [];
  lines.forEach((cells, index) => {
    if (cells.every((cell) => cell.trim() === '')) return;
    const line = index + 2;
    const cell = (column: AttendanceColumn): string => {
      const at = columns[column];
      return at === undefined ? '' : (cells[at] ?? '').trim();
    };
    const fail = (column: AttendanceColumn) => problems.push({ line, column });
    const text = (column: AttendanceColumn): string => {
      const value = cell(column);
      if (!value) fail(column);
      return value;
    };
    const employeeCode = text('employeeCode');
    const customerCode = text('customerCode');
    const contractReference = text('contractReference');
    const post = /^\d{1,4}$/.test(cell('postNumber')) ? Number(cell('postNumber')) : null;
    if (post === null || post < 1) fail('postNumber');
    const date = isoDate(cell('date'));
    if (!date) fail('date');
    const start = hhmm(cell('start'));
    if (start === undefined) fail('start');
    const end = hhmm(cell('end'));
    if (end === undefined) fail('end');
    const hours = hoursToThousandths(cell('hours'));
    if (hours === null) fail('hours');
    const kind = cell('kind').toUpperCase();
    if (kind !== 'TURNO' && kind !== 'RELEVO') fail('kind');
    const status = cell('status').toUpperCase();
    if (status !== 'PRESENTE' && status !== 'AUSENCIA') fail('status');
    const rest = cell('restDay').toLowerCase();
    if (!YES.includes(rest) && !NO.includes(rest)) fail('restDay');
    if (problems.some((problem) => problem.line === line)) return;
    numbers.push(line);
    rows.push({
      employeeCode,
      customerCode,
      contractReference,
      postNumber: post as number,
      date: date as string,
      start: start ?? null,
      end: end ?? null,
      hours: hours as number,
      kind: kind as 'TURNO' | 'RELEVO',
      status: status as 'PRESENTE' | 'AUSENCIA',
      restDay: YES.includes(rest)
    });
  });
  return { rows, lines: numbers, problems, missing: [] };
}

/** The days of a period, ISO, from its start to its end. */
export function periodDays(start: string, end: string): string[] {
  const days: string[] = [];
  const day = new Date(`${start}T00:00:00Z`);
  const last = new Date(`${end}T00:00:00Z`);
  while (day <= last) {
    days.push(day.toISOString().slice(0, 10));
    day.setUTCDate(day.getUTCDate() + 1);
  }
  return days;
}

/** The mark of a matrix cell (UC-PRL-012): `T` a shift, `R` a relief, `A` an absence; several rows of a day join with a space. */
export function markOf(row: { kind: string; status: string }): 'T' | 'R' | 'A' {
  if (row.status === 'AUSENCIA') return 'A';
  return row.kind === 'RELEVO' ? 'R' : 'T';
}

/** A novelty's quantity in its unit: days or hours, thousandths shown with up to three decimals. */
export function noveltyUnit(kind: NoveltyKind): 'days' | 'hours' {
  return kind === 'AUSENCIA_DIAS' || kind === 'VACACION_DIAS' ? 'days' : 'hours';
}

/**
 * The text of a refused quantity (T-PRL P4, UC-PRL-014, BR-PRL-049): an `OUT_OF_RANGE` that carries the `maximum` the day's balance
 * allows (a vacation novelty above the days left, in thousandths) says the number, with the quantity formatted by [format]; any other
 * refusal is null and the generic field text applies.
 */
export function quantityFailure(
  code: string,
  params: Readonly<Record<string, unknown>>,
  format: (thousandths: number) => string
): { key: string; params: Record<string, unknown> } | null {
  const maximum = Number(params['maximum']);
  if (code !== 'OUT_OF_RANGE' || params['maximum'] === undefined || !Number.isFinite(maximum)) return null;
  return { key: 'payroll.attendance.noveltiesDialog.quantityMax', params: { maximum: format(maximum) } };
}
