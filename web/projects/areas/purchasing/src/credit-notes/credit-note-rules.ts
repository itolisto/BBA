import type { InvoiceLineView, SupplierCreditNoteRequest, SupplierCreditNoteResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';
import { parseQuantity } from '@bba/ui';
import { type DocActionState, HIDDEN_ACTION, authorBarred, sortIn, statusesOf } from '../list-rules';
import { dateFilterOf, idFilterOf, orderPageOf, searchOf } from '../order-rules';

/**
 * Slice 14d-1 (UC-PAY-050..053, BR-PAY-049): the supplier's credit notes, as the web reads the URL, builds the body and decides
 * which actions to offer. The API decides again on every one.
 */
export type CreditNoteStatus = SupplierCreditNoteResponse['status'];

export const CREDIT_NOTE_STATUSES: readonly CreditNoteStatus[] = ['CONTABILIZADA', 'ANULADA'];

export const CREDIT_NOTE_TONE: Readonly<Record<CreditNoteStatus, StatusTone>> = { CONTABILIZADA: 'success', ANULADA: 'neutral' };

/** UC-PAY-051: `noteDate`, `number` and `total`; the date newest first by default. */
export const CREDIT_NOTE_SORTS = ['-noteDate', 'noteDate', '-number', 'number', '-total', 'total'] as const;
export const DEFAULT_CREDIT_NOTE_SORT = '-noteDate';

export const CREDIT_NOTE_REASON_LENGTH = 500;
export const CREDIT_NOTE_DTE_SERIES_LENGTH = 20;
export const CREDIT_NOTE_DTE_NUMBER_LENGTH = 40;
export const CREDIT_NOTE_DTE_AUTHORIZATION_LENGTH = 100;
export const MAX_CREDIT_NOTE_LINES = 50;
export const MAX_CREDIT_NOTE_AMOUNT = 1_000_000_000_000;

/** The list's state as the URL holds it (`?estado=&factura=&desde=&hasta=&q=&orden=&pagina=`). */
export interface CreditNoteListUrl {
  readonly estado?: string;
  readonly factura?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface CreditNoteQuery {
  status?: CreditNoteStatus[];
  invoiceId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

/** The query for the URL's state; a malformed value is left out, an inverted range keeps only its start. */
export function creditNoteListQuery(url: CreditNoteListUrl, size: number): CreditNoteQuery {
  const status = statusesOf(CREDIT_NOTE_STATUSES, url.estado);
  const invoice = idFilterOf(url.factura);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = searchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(invoice ? { invoiceId: invoice } : {}),
    ...(from ? { from } : {}),
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: sortIn(CREDIT_NOTE_SORTS, DEFAULT_CREDIT_NOTE_SORT, url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** The kinds of a posted invoice's line a note can cite: goods are returned, an expense's amount is lowered (UC-PAY-050). */
export function creditableKind(line: Pick<InvoiceLineView, 'kind'>): 'DEVOLUCION' | 'IMPORTE' | null {
  if (line.kind === 'INVENTARIO') return 'DEVOLUCION';
  if (line.kind === 'GASTO') return 'IMPORTE';
  return null;
}

/** A line of the form: the invoice's line it cites, whether it is included and what is typed (a quantity or an amount). */
export interface DraftNoteLine {
  readonly invoiceLineNo: number;
  readonly kind: 'DEVOLUCION' | 'IMPORTE';
  readonly included: boolean;
  /** Thousandths as typed, for a return; empty otherwise. */
  readonly quantityText: string;
  /** Cents, for an amount lowered. */
  readonly amount: number | null;
  readonly description: string;
}

/** The thousandths a return line types, or null when the text is not a positive quantity. */
export function typedQuantity(line: Pick<DraftNoteLine, 'quantityText'>): number | null {
  const value = parseQuantity(line.quantityText);
  return value !== null && value > 0 ? value : null;
}

/** Whether an included line has what it needs (UC-PAY-050 step 1). */
export function noteLineComplete(line: DraftNoteLine): boolean {
  if (!line.included) return true;
  return line.kind === 'DEVOLUCION' ? typedQuantity(line) !== null : line.amount !== null && line.amount >= 1;
}

/** The note is ready when at least one line is included and every included line is complete. */
export function noteLinesReady(lines: readonly DraftNoteLine[]): boolean {
  const included = lines.filter((line) => line.included);
  return included.length >= 1 && included.length <= MAX_CREDIT_NOTE_LINES && included.every(noteLineComplete);
}

export interface DraftCreditNote {
  readonly invoiceId: string;
  readonly dteSeries: string;
  readonly dteNumber: string;
  readonly dteAuthorization: string;
  readonly noteDate: string;
  readonly reason: string;
  readonly lines: readonly DraftNoteLine[];
}

/** UC-PAY-050's body: texts trimmed, the optional ones left out, only the included lines, a return's quantity or an amount. */
export function creditNoteBody(draft: DraftCreditNote): SupplierCreditNoteRequest {
  const authorization = draft.dteAuthorization.trim();
  const reason = draft.reason.trim();
  return {
    invoiceId: draft.invoiceId,
    dteSeries: draft.dteSeries.trim(),
    dteNumber: draft.dteNumber.trim(),
    ...(authorization ? { dteAuthorization: authorization } : {}),
    noteDate: draft.noteDate,
    ...(reason ? { reason } : {}),
    lines: draft.lines
      .filter((line) => line.included)
      .map((line) => {
        const description = line.description.trim();
        return {
          kind: line.kind,
          invoiceLineNo: line.invoiceLineNo,
          ...(line.kind === 'DEVOLUCION' ? { quantity: typedQuantity(line) as number } : { amount: line.amount as number }),
          ...(description ? { description } : {})
        };
      })
  };
}

/**
 * UC-PAY-053: "Anular" on a posted note for who holds `supplier_invoice.void`, disabled for who recorded it (BR-APR-007); the API
 * also refuses a void whose invoice's period or later stock movements forbid it, and says why in the dialog.
 */
export function creditNoteVoidOf(
  note: Pick<SupplierCreditNoteResponse, 'status' | 'recordedBy'>,
  me: string | null,
  can: (permission: string) => boolean
): DocActionState {
  return note.status === 'CONTABILIZADA'
    ? authorBarred(true, 'supplier_invoice.void', note.recordedBy.id, me, can)
    : HIDDEN_ACTION;
}
