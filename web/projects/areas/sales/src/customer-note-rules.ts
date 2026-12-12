import type { CustomerNoteRequest, CustomerNoteResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';
import { noteSearchOf } from './sale-note-rules';
import { dateFilterOf, idFilterOf, pageOf } from './sale-rules';

export type CustomerNoteStatus = CustomerNoteResponse['status'];
export type CustomerNoteKind = CustomerNoteResponse['kind'];

/** BR-SAL-036: a note is requested, then approved (it posts), rejected or withdrawn; a posted one is voided, never deleted. */
export const CUSTOMER_NOTE_STATUSES: readonly CustomerNoteStatus[] = ['PENDIENTE', 'CONTABILIZADA', 'RECHAZADA', 'RETIRADA', 'ANULADA'];
export const CUSTOMER_NOTE_KINDS: readonly CustomerNoteKind[] = ['CARGO', 'ABONO'];

/** The status tones of components.md, "Status tone table" (Customer note). */
export const CUSTOMER_NOTE_TONE: Readonly<Record<CustomerNoteStatus, StatusTone>> = {
  PENDIENTE: 'warning',
  CONTABILIZADA: 'success',
  RECHAZADA: 'danger',
  RETIRADA: 'neutral',
  ANULADA: 'neutral'
};

/** UC-SAL-027: the sortable fields; the note's date, newest first, by default. */
export const CUSTOMER_NOTE_SORTS = ['-noteDate', 'noteDate', '-number', 'number', '-amount', 'amount'] as const;
export const DEFAULT_CUSTOMER_NOTE_SORT = '-noteDate';

export const CUSTOMER_NOTE_REASON_LENGTH = 500;
/** UC-SAL-029 E3: the largest amount, in cents, and the most documents an abono lowers. */
export const MAX_NOTE_AMOUNT = 1_000_000_000_000;
export const MAX_NOTE_DOCUMENTS = 50;
export const FIRST_NOTE_DATE = '2026-01-01';

export interface CustomerNoteListUrl {
  readonly estado?: string;
  readonly tipo?: string;
  readonly cliente?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /customer-notes`. */
export interface CustomerNoteQuery {
  status?: CustomerNoteStatus[];
  kind?: CustomerNoteKind;
  customerId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function customerNoteStatusFilterOf(estado: string | undefined): CustomerNoteStatus | null {
  return (CUSTOMER_NOTE_STATUSES as readonly string[]).includes(estado ?? '') ? (estado as CustomerNoteStatus) : null;
}

export function customerNoteKindFilterOf(tipo: string | undefined): CustomerNoteKind | null {
  return (CUSTOMER_NOTE_KINDS as readonly string[]).includes(tipo ?? '') ? (tipo as CustomerNoteKind) : null;
}

export function customerNoteSortOf(orden: string | undefined): string {
  return (CUSTOMER_NOTE_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_CUSTOMER_NOTE_SORT;
}

/** The query for the URL's state; a malformed value of the URL is left out (the API would refuse it). */
export function customerNoteListQuery(url: CustomerNoteListUrl, size: number): CustomerNoteQuery {
  const status = customerNoteStatusFilterOf(url.estado);
  const kind = customerNoteKindFilterOf(url.tipo);
  const customer = idFilterOf(url.cliente);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = noteSearchOf(url.q);
  return {
    ...(status ? { status: [status] } : {}),
    ...(kind ? { kind } : {}),
    ...(customer ? { customerId: customer } : {}),
    ...(from ? { from } : {}),
    // `from` after `to` is refused by the API (UC-SAL-027 E2): the end is dropped until it makes sense.
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: customerNoteSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

// ---- Who may do what with a note ----------------------------------------------------------------------------------------------------

export interface CustomerNoteActors {
  /** The signed-in user's id. */
  readonly me: string | null;
  readonly canCreate: boolean;
  readonly canApprove: boolean;
}

export interface CustomerNoteOffers {
  /** "Aprobar" and "Rechazar" are shown (a holder of `customer_note.approve`, a pending note). */
  readonly decide: boolean;
  /** BR-APR-002: the requester cannot decide it; shown disabled with the reason said in words. */
  readonly decideBarred: boolean;
  /** "Retirar": the requester of a pending note, holder of `customer_note.create`. */
  readonly withdraw: boolean;
  /** "Anular nota": a holder of `customer_note.approve` on a posted note. */
  readonly void: boolean;
  /** BR-APR-007: neither the requester nor the approver voids it. */
  readonly voidBarred: boolean;
}

type OfferNote = Pick<CustomerNoteResponse, 'status'> & {
  readonly round: { readonly requestedBy: { readonly id: string }; readonly decidedBy?: { readonly id: string } | null };
};

/** The actions a note's page and list offer: the permission and the state, a bar of segregation of duties disabled with its reason. */
export function customerNoteOffers(note: OfferNote, actors: CustomerNoteActors): CustomerNoteOffers {
  const requester = actors.me !== null && note.round.requestedBy.id === actors.me;
  const decider = actors.me !== null && !!note.round.decidedBy && note.round.decidedBy.id === actors.me;
  const pending = note.status === 'PENDIENTE';
  const posted = note.status === 'CONTABILIZADA';
  return {
    decide: pending && actors.canApprove,
    decideBarred: pending && actors.canApprove && requester,
    withdraw: pending && actors.canCreate && requester,
    void: posted && actors.canApprove,
    voidBarred: posted && actors.canApprove && (requester || decider)
  };
}

// ---- The request form ---------------------------------------------------------------------------------------------------------------

/** A document an abono may lower: a credit sale or a posted cargo of the customer, with its open balance now. */
export interface OpenDocument {
  readonly type: 'SALE' | 'CUSTOMER_NOTE';
  readonly id: string;
  readonly number: string;
  readonly date: string;
  readonly dueDate: string;
  readonly total: number;
  readonly balance: number;
}

/** The documents oldest due date first, then by number: the order the form lists them and spreads the amount in. */
export function sortDocuments<T extends Pick<OpenDocument, 'dueDate' | 'number'>>(documents: readonly T[]): T[] {
  return [...documents].sort((a, b) => (a.dueDate === b.dueDate ? a.number.localeCompare(b.number) : a.dueDate < b.dueDate ? -1 : 1));
}

/**
 * The amount of an abono over the documents, oldest due date first, each up to its balance: the amount each takes, null for the ones
 * left out. Null when the amount is not positive or the documents cannot hold it (the user then types them).
 */
export function spreadOverDocuments(amount: number | null, documents: readonly Pick<OpenDocument, 'balance'>[]): (number | null)[] | null {
  if (amount === null || amount <= 0) return null;
  let left = amount;
  const result = documents.map((document) => {
    const take = Math.min(left, document.balance);
    left -= take;
    return take > 0 ? take : null;
  });
  return left === 0 ? result : null;
}

export interface AbonoSummary {
  /** Cents applied to documents. */
  readonly applied: number;
  /** The abono's amount less what is applied; 0 when they meet (BR-SAL-036: the applications add up to the amount). */
  readonly unapplied: number;
  /** Documents with an amount. */
  readonly count: number;
}

/** What the lines apply, and what is left of the typed amount: the two must meet before sending (UC-SAL-029 E3). */
export function abonoSummary(amount: number | null, amounts: readonly (number | null)[]): AbonoSummary {
  const chosen = amounts.filter((value): value is number => value !== null && value > 0);
  const applied = chosen.reduce((sum, value) => sum + value, 0);
  return { applied, unapplied: (amount ?? 0) - applied, count: chosen.length };
}

/** The earliest date an abono may carry: not before any chosen document (UC-SAL-029 E5, `OUT_OF_RANGE`). */
export function minimumNoteDate(documentDates: readonly string[]): string {
  return documentDates.reduce((latest, date) => (date > latest ? date : latest), FIRST_NOTE_DATE);
}

export interface NoteHeader {
  readonly kind: CustomerNoteKind;
  readonly customerId: string;
  readonly noteDate: string;
  readonly branchId: string;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly projectId: string | null;
  readonly amount: number;
  readonly counterAccountId: string;
  readonly reason: string;
}

export interface NoteDocumentLine {
  readonly document: Pick<OpenDocument, 'type' | 'id'>;
  readonly amount: number | null;
}

/**
 * The body of `POST /customer-notes` (UC-SAL-029): a cargo has no applications; an abono sends one per document with an amount,
 * `saleId` for a sale and `customerNoteId` for a cargo (exactly one). `rows` maps each sent application to the page's row.
 */
export function noteRequestBody(header: NoteHeader, lines: readonly NoteDocumentLine[]): { body: CustomerNoteRequest; rows: number[] } {
  const body: CustomerNoteRequest = {
    kind: header.kind,
    customerId: header.customerId,
    noteDate: header.noteDate,
    branchId: header.branchId,
    amount: header.amount,
    counterAccountId: header.counterAccountId,
    reason: header.reason.trim(),
    ...(header.costCenterId ? { costCenterId: header.costCenterId } : {}),
    ...(header.businessLineId ? { businessLineId: header.businessLineId } : {}),
    ...(header.projectId ? { projectId: header.projectId } : {})
  };
  if (header.kind === 'CARGO') return { body, rows: [] };
  const rows: number[] = [];
  const applications: NonNullable<CustomerNoteRequest['applications']> = [];
  lines.forEach((line, index) => {
    if (line.amount === null || line.amount <= 0) return;
    applications.push(
      line.document.type === 'SALE'
        ? { saleId: line.document.id, amount: line.amount }
        : { customerNoteId: line.document.id, amount: line.amount }
    );
    rows.push(index);
  });
  return { body: { ...body, applications }, rows };
}

export interface FeeHeader {
  readonly receiptReturnId: string;
  readonly bankMovementId: string;
  readonly noteDate: string;
  readonly branchId: string;
  readonly reason: string;
}

/**
 * The returned cheque's fee (UC-SAL-029 A1): the return, the bank's debit movement, the date, the branch and the reason; the
 * customer, the amount and the counter account are the receipt's and the movement's, so none of them is sent.
 */
export function feeRequestBody(header: FeeHeader): CustomerNoteRequest {
  return {
    receiptReturnId: header.receiptReturnId,
    bankMovementId: header.bankMovementId,
    noteDate: header.noteDate,
    branchId: header.branchId,
    reason: header.reason.trim()
  };
}

/** An API field path `applications[2].amount` as the sent application's index and the field name; null index for another path. */
export function noteApplicationPath(path: string): { index: number | null; field: string } {
  const match = /^applications\[(\d+)\]\.(\w+)$/.exec(path);
  return match ? { index: Number(match[1]), field: match[2] } : { index: null, field: path };
}

/** The 1-based line of a refusal (`params.line`) as the sent application's 0-based index mapped to the page's row, or null. */
export function rowOfApplication(rows: readonly number[], line: unknown): number | null {
  if (typeof line !== 'number') return null;
  const row = rows[line - 1];
  return row === undefined ? null : row;
}
