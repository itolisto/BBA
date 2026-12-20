import type { AssociationLotResponse, AssociationLotReturnResponse } from '@bba/api';

/** The statuses of a lot of discounts (UC-ASO-062, BR-ASO-024..027). */
export const LOT_STATUSES = ['EMITIDO', 'ENVIADO', 'APLICADO', 'ANULADO'] as const;
export type LotStatus = (typeof LOT_STATUSES)[number];

/** The status tone of a lot (listed in the design system's status tone table, `components.md`). */
export const LOT_TONE: Record<LotStatus, 'info' | 'warning' | 'success' | 'neutral'> = {
  EMITIDO: 'info',
  ENVIADO: 'warning',
  APLICADO: 'success',
  ANULADO: 'neutral'
};

/** The status a query value names, or null for none or an unknown one. */
export const statusOf = (value: string | null | undefined): LotStatus | null =>
  (LOT_STATUSES as readonly string[]).includes(value ?? '') ? (value as LotStatus) : null;

/** A month as `YYYY-MM`, or null when it is not one the API takes (2000-01 to 2100-12). */
export function monthOf(value: string | null | undefined): string | null {
  const found = /^(\d{4})-(0[1-9]|1[0-2])$/.exec(value ?? '');
  if (!found) return null;
  const year = Number(found[1]);
  return year >= 2000 && year <= 2100 ? found[0] : null;
}

/** The month of a `YYYY-MM-DD` date. */
export const monthOfDate = (iso: string): string => iso.slice(0, 7);

/** The month before or after [month], by [step]. */
export function shiftMonth(month: string, step: number): string {
  const [year, number] = month.split('-').map(Number);
  const index = year * 12 + (number - 1) + step;
  return `${Math.floor(index / 12)}-${String((index % 12) + 1).padStart(2, '0')}`;
}

/** What the caller may do with a lot, from its status, the cancellation waiting and the last return (UC-ASO-064..068). */
export interface LotActions {
  readonly send: boolean;
  readonly upload: boolean;
  readonly apply: boolean;
  readonly download: boolean;
  readonly cancel: boolean;
  readonly decideCancel: boolean;
}

export const LOT_CREATE = 'association_lot.create';
export const LOT_CANCEL = 'association_lot.cancel';
export const LOT_APPROVE = 'association_lot.approve';

/** The last return in time: the one an apply uses. */
export const lastReturn = (lot: Pick<AssociationLotResponse, 'returns'>): AssociationLotReturnResponse | null =>
  lot.returns.find((item) => item.last) ?? null;

/**
 * The actions of a lot the caller is offered. The server decides each (the status, the bar on the requester of a cancellation, the
 * segregation of duties); this only leaves out what no answer could be but a refusal.
 */
export function lotActions(
  lot: { readonly status: string; readonly cancelPending: boolean } & Partial<Pick<AssociationLotResponse, 'returns'>>,
  can: (code: string) => boolean
): LotActions {
  const open = lot.status === 'EMITIDO' || lot.status === 'ENVIADO';
  const last = lot.returns ? lastReturn({ returns: lot.returns }) : null;
  return {
    send: lot.status === 'EMITIDO' && !lot.cancelPending && can(LOT_CREATE),
    upload: lot.status === 'ENVIADO' && !lot.cancelPending && can(LOT_CREATE),
    apply: lot.status === 'ENVIADO' && !lot.cancelPending && !!last?.clean && can(LOT_CREATE),
    download: true,
    cancel: open && !lot.cancelPending && can(LOT_CANCEL),
    decideCancel: open && lot.cancelPending && can(LOT_APPROVE)
  };
}

/** The longest text of a send's reference, a return's entry reference (UC-ASO-064, UC-ASO-065). */
export const LOT_REFERENCE_MAX = 80;
/** The reasons' longest texts: a cancellation's (5 to 300 characters) and its rejection's (1 to 300). */
export const LOT_REASON_MAX = 300;

/** The return's file: one XLSX of up to 12 MB (BR-ASO-025). */
export const RETURN_MAX_BYTES = 12 * 1024 * 1024;
export const RETURN_TYPE = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
export const RETURN_EXTENSIONS = ['.xlsx'];

/** The cell codes a return's validation lists (UC-ASO-065), the ones the web has a text for. */
export const RETURN_CELL_CODES = [
  'NOT_XLSX',
  'NO_SHEET',
  'HEADERS_CHANGED',
  'EXTRA_COLUMN',
  'TOO_MANY_ROWS',
  'ROW_CHANGED',
  'LOAN_UNKNOWN',
  'LOAN_MISSING',
  'LOAN_DUPLICATE',
  'DEDUCTED_MISSING',
  'NOT_A_NUMBER',
  'NEGATIVE',
  'OVER_REQUESTED',
  'FORMULA',
  'CELL_ERROR',
  'REASON_REQUIRED',
  'REASON_TOO_LONG',
  'FILE_CHANGED'
] as const;

/** The translation key of a cell code; an unknown one is shown as its raw code (`web/CLAUDE.md`). */
export const cellCodeKey = (code: string): string | null =>
  (RETURN_CELL_CODES as readonly string[]).includes(code) ? `association.lots.cell.${code}` : null;

/** The `cells` of an `ASO_LOT_RETURN_INVALID` answer, read defensively from its params. */
export function cellsOf(params: Record<string, unknown> | undefined): { cell: string | null; code: string }[] {
  const cells = params?.['cells'];
  if (!Array.isArray(cells)) return [];
  return cells.flatMap((item) => {
    if (typeof item !== 'object' || item === null) return [];
    const { cell, code } = item as { cell?: unknown; code?: unknown };
    return typeof code === 'string' ? [{ cell: typeof cell === 'string' ? cell : null, code }] : [];
  });
}
