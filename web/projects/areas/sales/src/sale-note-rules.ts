import type {
  SaleDebitLineRequest,
  SaleDebitNoteRequest,
  SaleNoteEntryLine,
  SaleNoteLineRequest,
  SaleNotePostingResponse,
  SaleNoteRequest,
  SaleNoteResponse,
  SaleResponse,
  VoidSaleRequest
} from '@bba/api';
import type { StatusTone } from '@bba/ui';
import { dateFilterOf, idFilterOf, pageOf } from './sale-rules';

export type SaleNoteStatus = SaleNoteResponse['status'];
export type SaleNoteType = SaleNoteResponse['type'];
export type SaleNoteReasonKind = SaleNoteResponse['reasonKind'];

/** BR-SAL-002, BR-SAL-043: a note is requested, then authorised, rejected, withdrawn or (within its month) cancelled; never deleted. */
export const SALE_NOTE_STATUSES: readonly SaleNoteStatus[] = ['PENDIENTE', 'AUTORIZADA', 'RECHAZADA', 'RETIRADA', 'ANULADA'];
export const SALE_NOTE_TYPES: readonly SaleNoteType[] = ['NCV', 'NDV'];
/** The reasons a credit note is requested for (UC-SAL-036), in the order of the form's select. */
export const SALE_NOTE_REASONS: readonly SaleNoteReasonKind[] = ['DEVOLUCION', 'DESCUENTO', 'ERROR', 'ANULACION'];

/** The status tones of components.md, "Status tone table" (Sale note). */
export const SALE_NOTE_TONE: Readonly<Record<SaleNoteStatus, StatusTone>> = {
  PENDIENTE: 'warning',
  AUTORIZADA: 'success',
  RECHAZADA: 'danger',
  RETIRADA: 'neutral',
  ANULADA: 'neutral'
};

/** UC-SAL-034: the sortable fields; the note's date, newest first, by default. */
export const SALE_NOTE_SORTS = ['-noteDate', 'noteDate', '-number', 'number', '-total', 'total'] as const;
export const DEFAULT_SALE_NOTE_SORT = '-noteDate';

export const NOTE_REASON_LENGTH = 500;
export const NOTE_SEARCH_LENGTH = 40;
/** BR-TAX-003: a note is dated at most 60 days after its sale. */
export const NOTE_WINDOW_DAYS = 60;
export const MAX_NOTE_LINES = 50;

export interface SaleNoteListUrl {
  readonly tipo?: string;
  readonly estado?: string;
  readonly venta?: string;
  readonly cliente?: string;
  readonly sucursal?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /sale-notes`. */
export interface SaleNoteQuery {
  type?: SaleNoteType[];
  status?: SaleNoteStatus[];
  saleId?: string;
  customerId?: string;
  branchId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function saleNoteStatusFilterOf(estado: string | undefined): SaleNoteStatus | null {
  return (SALE_NOTE_STATUSES as readonly string[]).includes(estado ?? '') ? (estado as SaleNoteStatus) : null;
}

export function saleNoteTypeFilterOf(tipo: string | undefined): SaleNoteType | null {
  return (SALE_NOTE_TYPES as readonly string[]).includes(tipo ?? '') ? (tipo as SaleNoteType) : null;
}

/** The part of the note's number searched: trimmed, at most 40 characters (UC-SAL-034), or null. */
export function noteSearchOf(q: string | undefined): string | null {
  const text = (q ?? '').trim().slice(0, NOTE_SEARCH_LENGTH);
  return text === '' ? null : text;
}

export function saleNoteSortOf(orden: string | undefined): string {
  return (SALE_NOTE_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_SALE_NOTE_SORT;
}

/** The query for the URL's state; a malformed value of the URL is left out (the API would refuse it). */
export function saleNoteListQuery(url: SaleNoteListUrl, size: number): SaleNoteQuery {
  const type = saleNoteTypeFilterOf(url.tipo);
  const status = saleNoteStatusFilterOf(url.estado);
  const sale = idFilterOf(url.venta);
  const customer = idFilterOf(url.cliente);
  const branch = idFilterOf(url.sucursal);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = noteSearchOf(url.q);
  return {
    ...(type ? { type: [type] } : {}),
    ...(status ? { status: [status] } : {}),
    ...(sale ? { saleId: sale } : {}),
    ...(customer ? { customerId: customer } : {}),
    ...(branch ? { branchId: branch } : {}),
    ...(from ? { from } : {}),
    // `from` after `to` is refused by the API (UC-SAL-034 E2): the end is dropped until it makes sense.
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: saleNoteSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

// ---- Who may do what with a note ----------------------------------------------------------------------------------------------------

export interface NoteActors {
  /** The signed-in user's id. */
  readonly me: string | null;
  readonly canCreate: boolean;
  readonly canAuthorize: boolean;
  readonly canVoid: boolean;
}

export interface NoteOffers {
  /** "Autorizar" and "Rechazar" are shown (a holder of `sale_note.authorize`, a pending note). */
  readonly decide: boolean;
  /** BR-APR-002: the requester cannot decide it; the buttons show disabled with the reason said in words. */
  readonly decideBarred: boolean;
  /** "Retirar": the requester of a pending note. */
  readonly withdraw: boolean;
  /** "Anular nota": a holder of `sale.void` on a certified authorised note. */
  readonly void: boolean;
  /** BR-APR-007: neither the requester nor the authoriser cancels it. */
  readonly voidBarred: boolean;
  /** BR-SAL-043: today is after the end of the note's month. */
  readonly voidWindowClosed: boolean;
}

type OfferNote = Pick<SaleNoteResponse, 'status' | 'createdBy' | 'authorisedBy' | 'voidableUntil'> & {
  readonly fel: Pick<SaleNoteResponse['fel'], 'status'>;
};

/**
 * The actions a note's page and list offer a user. The UI only hides and explains (the server decides, UC-SAL-038..041): each needs
 * its permission and the state it applies to, and a bar of segregation of duties is shown as disabled with its reason.
 */
export function noteOffers(note: OfferNote, actors: NoteActors, today: string): NoteOffers {
  const pending = note.status === 'PENDIENTE';
  const cancellable = note.status === 'AUTORIZADA' && note.fel.status === 'CERTIFICADO';
  const windowClosed = cancellable && !!note.voidableUntil && today > note.voidableUntil;
  return {
    decide: pending && actors.canAuthorize,
    decideBarred: pending && actors.canAuthorize && actors.me !== null && note.createdBy === actors.me,
    withdraw: pending && actors.canCreate && actors.me !== null && note.createdBy === actors.me,
    void: cancellable && actors.canVoid,
    voidBarred: cancellable && actors.canVoid && actors.me !== null && (note.createdBy === actors.me || note.authorisedBy === actors.me),
    voidWindowClosed: windowClosed
  };
}

// ---- The credit note's request form -----------------------------------------------------------------------------------------------------

/** Adds days to an ISO date (UTC arithmetic: the date has no time). */
export function addDays(iso: string, days: number): string {
  const [year, month, day] = iso.split('-').map(Number);
  const date = new Date(Date.UTC(year, month - 1, day + days));
  return date.toISOString().slice(0, 10);
}

/** BR-TAX-003: the last date a note on the sale may carry. */
export function noteDeadline(saleDate: string): string {
  return addDays(saleDate, NOTE_WINDOW_DAYS);
}

/** The latest date the form offers: today, or the deadline when it comes first. The API refuses a future date. */
export function noteDateMax(saleDate: string, today: string): string {
  const deadline = noteDeadline(saleDate);
  return deadline < today ? deadline : today;
}

/** Whether today is already past the sale's 60 days (UC-SAL-036 E5): no note can be dated today. */
export function windowClosed(saleDate: string, today: string): boolean {
  return today > noteDeadline(saleDate);
}

// ---- Why a sale takes no note -------------------------------------------------------------------------------------------------------

/** Why a sale takes no further note of a type: the server's refusals (UC-SAL-036 E3), the consumer final, and nothing left to credit. */
export type NoteBlock = 'ASSET_SALE' | 'ADVANCE' | 'REJECTED' | 'ANNULLED' | 'NOT_CERTIFIED' | 'FINAL_CONSUMER' | 'NOTHING_LEFT';

/** What of a sale says whether a note may be requested on it. */
export type NoteSale = Pick<
  SaleResponse,
  'status' | 'felStatus' | 'condition' | 'kind' | 'assetSale' | 'advanceApplied' | 'advanceBalance' | 'creditNoteAvailable'
> & { receiver: Pick<SaleResponse['receiver'], 'idKind'> };

/**
 * Why [sale] takes no further note of [type], or null when it takes one; the API decides. In the server's order: a fixed-asset sale, a
 * sale that applied advances (or, for a debit note, an advance), not certified or annulled, the consumer final (V344:R-74), and for a
 * credit note nothing left to credit (a credit sale's ceiling of BR-SAL-050, an advance's balance). The 60 days (BR-TAX-003) are not
 * here: a note dated within them is still taken afterwards.
 */
export function noteBlockOf(sale: NoteSale, type: SaleNoteType): NoteBlock | null {
  if (sale.assetSale) return 'ASSET_SALE';
  if ((type === 'NDV' && sale.kind === 'ANTICIPO') || sale.advanceApplied > 0) return 'ADVANCE';
  if (sale.felStatus === 'RECHAZADO') return 'REJECTED';
  if (sale.status === 'ANULADA') return 'ANNULLED';
  if (sale.felStatus !== 'CERTIFICADO') return 'NOT_CERTIFIED';
  if (sale.receiver.idKind === 'CF') return 'FINAL_CONSUMER';
  if (type === 'NDV') return null;
  if (sale.condition === 'CREDITO') return (sale.creditNoteAvailable ?? 0) > 0 ? null : 'NOTHING_LEFT';
  return sale.kind === 'ANTICIPO' && sale.advanceBalance === 0 ? 'NOTHING_LEFT' : null;
}

/**
 * Whether the sale's page offers "Crear nota de crédito" (UC-SAL-036 E3, E4, BR-SAL-040, BR-SAL-050): a credit sale of goods or
 * services that takes one, paid or not while something can still be credited, to a holder of `sale_note.create`.
 */
export function creditNoteOffered(sale: NoteSale, canCreate: boolean): boolean {
  return canCreate && sale.condition === 'CREDITO' && sale.kind === 'VENTA' && noteBlockOf(sale, 'NCV') === null;
}

/** The sale's line as the room arithmetic reads it. */
export interface RoomSaleLine {
  readonly lineNo: number;
  /** `PRODUCTO` takes a quantity returned under `DEVOLUCION`; `SERVICIO` (and a line with no product) takes an amount. */
  readonly kind: 'PRODUCTO' | 'SERVICIO';
  /** Thousandths sold. */
  readonly quantity: number;
  /** Cents net of the line's discount, IVA included: the line's base plus its IVA (the server's `rooms()`, BR-SAL-044). */
  readonly net: number;
}

/** A line of a note as the room arithmetic reads it. */
export interface RoomNoteLine {
  readonly saleLineNo: number;
  readonly amount: number;
  readonly quantityReturned: number;
}

export interface RoomNote {
  readonly status: SaleNoteStatus;
  /** A debit note raises what is owed and takes no room of a line (BR-SAL-044 as revised); absent means a credit note. */
  readonly type?: SaleNoteType;
  readonly lines: readonly RoomNoteLine[];
}

/** What a sale's line still allows a new note to take. */
export interface LineRoom extends RoomSaleLine {
  /** Cents the live notes already take. */
  readonly takenAmount: number;
  /** Thousandths the live notes already return. */
  readonly takenQuantity: number;
  readonly availableAmount: number;
  readonly availableQuantity: number;
}

/** The sale's lines for the room arithmetic: the line's net is its base plus its IVA. */
export function roomLines(sale: Pick<SaleResponse, 'lines'>): RoomSaleLine[] {
  return (sale.lines ?? []).map((line) => ({
    lineNo: line.lineNo,
    kind: line.product?.kind === 'PRODUCTO' ? 'PRODUCTO' : 'SERVICIO',
    quantity: line.quantity,
    net: line.base + line.vat
  }));
}

/**
 * Each sale line's room after the live notes (BR-SAL-044, BR-SAL-039): the notes `PENDIENTE` and `AUTORIZADA` take the amount (and, for
 * goods, the quantity) they carry; a rejected, withdrawn or cancelled one takes nothing. The same sums as the server's, read under
 * its lock when the note is sent, so a note another person requests meanwhile is still answered by `SAL_SALE_NOTE_ABOVE_SALE`.
 */
export function lineRooms(lines: readonly RoomSaleLine[], notes: readonly RoomNote[]): LineRoom[] {
  const amounts = new Map<number, number>();
  const quantities = new Map<number, number>();
  for (const note of notes) {
    if (note.type === 'NDV') continue;
    if (note.status !== 'PENDIENTE' && note.status !== 'AUTORIZADA') continue;
    for (const line of note.lines) {
      amounts.set(line.saleLineNo, (amounts.get(line.saleLineNo) ?? 0) + line.amount);
      quantities.set(line.saleLineNo, (quantities.get(line.saleLineNo) ?? 0) + line.quantityReturned);
    }
  }
  return lines.map((line) => {
    const takenAmount = amounts.get(line.lineNo) ?? 0;
    const takenQuantity = quantities.get(line.lineNo) ?? 0;
    return {
      ...line,
      takenAmount,
      takenQuantity,
      availableAmount: Math.max(0, line.net - takenAmount),
      availableQuantity: Math.max(0, line.quantity - takenQuantity)
    };
  });
}

/**
 * How a credit note of [total] on a credit sale splits, as of now (BR-SAL-050): it lowers the open balance first and the rest, already
 * paid, is owed to the customer. A note or a receipt recorded before the authorisation changes it.
 */
export function noteSplit(total: number, balance: number): { lowers: number; owed: number } {
  const lowers = Math.max(0, Math.min(total, balance));
  return { lowers, owed: total - lowers };
}

/** Where a credit on a credit sale goes: to the invoice's balance, owed back to the customer, or both (BR-SAL-050). */
export type SaldoRefund = 'saldo' | 'owed' | 'both';

/**
 * How the form names a credit sale's refund: by the split of what is typed, and, with nothing typed, by whether the invoice still
 * has a balance to lower.
 */
export function saldoRefundOf(total: number, balance: number): SaldoRefund {
  if (total <= 0) return balance > 0 ? 'saldo' : 'owed';
  const { lowers, owed } = noteSplit(total, balance);
  if (lowers === 0) return 'owed';
  return owed === 0 ? 'saldo' : 'both';
}

/**
 * The credit a returned quantity is worth, as the form shows it before sending (an estimate: the server derives the amount at the
 * line's net unit price and shows it back, UC-SAL-036): the line's net times the quantity over what was sold, rounded to the cent,
 * never above the line's room. Integer arithmetic only (a big integer for the product).
 */
export function estimatedCredit(
  room: Pick<LineRoom, 'net' | 'quantity' | 'availableAmount'> & Partial<Pick<LineRoom, 'availableQuantity'>>,
  quantityReturned: number
): number {
  if (room.quantity <= 0 || quantityReturned <= 0) return 0;
  // The server credits what is left of the line when the whole of what is left comes back (UC-SAL-036): the cash refund's proof binds the total.
  if (quantityReturned === room.availableQuantity) return room.availableAmount;
  const exact = (BigInt(room.net) * BigInt(quantityReturned) * 2n + BigInt(room.quantity)) / (2n * BigInt(room.quantity));
  return Math.min(Number(exact), room.availableAmount);
}

/** How the form takes a line: a quantity (goods under `DEVOLUCION`) or an amount (anything else). */
export type LineInput = 'QUANTITY' | 'AMOUNT';

export function lineInputOf(kind: RoomSaleLine['kind'], reasonKind: SaleNoteReasonKind): LineInput {
  return kind === 'PRODUCTO' && reasonKind === 'DEVOLUCION' ? 'QUANTITY' : 'AMOUNT';
}

/** A line the user typed: the quantity in thousandths (goods under `DEVOLUCION`) or the amount in cents (IVA included). */
export interface DraftNoteLine {
  readonly saleLineNo: number;
  readonly kind: RoomSaleLine['kind'];
  readonly quantity: number | null;
  readonly amount: number | null;
}

export interface NoteHeader {
  readonly saleId: string;
  readonly reasonKind: SaleNoteReasonKind;
  readonly reason: string;
  readonly noteDate: string;
  /** Slice 15d stage 4 (UC-SAL-036 A1, A2): how a cash sale's note is refunded; none is `SALDO`, a credit sale's. */
  readonly refund?: NoteRefund;
  /** What became of the units taken back (UC-SAL-036 E11); absent when the note takes none back. */
  readonly goods?: NoteGoods;
}

// ---- What happened to the goods (V344 N-103, BR-SAL-039) ----------------------------------------------------------------------------

export type GoodsOutcome = NonNullable<SaleNoteRequest['goodsOutcome']>;
export const GOODS_OUTCOMES: readonly GoodsOutcome[] = ['RECIBIDA', 'NO_SALIO'];
/** A choice of the form only, never sent: the customer still has units, so the note cannot be requested (BR-SAL-044). */
export const GOODS_WITH_CUSTOMER = 'CON_CLIENTE';
export const GOODS_REFERENCE_MIN = 3;
export const GOODS_REFERENCE_MAX = 80;

export interface NoteGoods {
  readonly outcome: GoodsOutcome;
  /** The warehouse's receipt; blank is absent (`goodsReferenceRequired` says when it may be). */
  readonly reference: string;
}

/**
 * Whether the note takes units back, which is when it says what happened to them: a goods line with a quantity typed under
 * `DEVOLUCION`, or an `ANULACION` of a sale with goods still to return.
 */
export function takesGoodsBack(rooms: readonly LineRoom[], reasonKind: SaleNoteReasonKind, drafts: readonly DraftNoteLine[]): boolean {
  if (reasonKind === 'ANULACION') return annulmentReturnsStock(rooms);
  return drafts.some((draft) => lineInputOf(draft.kind, reasonKind) === 'QUANTITY' && (draft.quantity ?? 0) > 0);
}

/**
 * The receipt's number is required only when the warehouse received the units, and never on a cash refund at the till
 * (V344:N-103a, N-103c): goods that never left need none. [outcome] is the form's choice, null before it.
 */
export function goodsReferenceRequired(refundForm: SaleNoteResponse['refundForm'], outcome: string | null): boolean {
  return outcome === ('RECIBIDA' satisfies GoodsOutcome) && refundForm !== 'EFECTIVO';
}

/**
 * UC-SAL-004 E23 (V344:N-103a): a void's warehouse receipt is required with `RECIBIDA`, except on a cash-terms sale counted in a cash
 * session, whatever its state now, and received whole in cash, whoever the customer is.
 */
export function voidReferenceRequired(
  sale: Pick<SaleResponse, 'condition' | 'cashSession' | 'receivedIn'>,
  outcome: string | null
): boolean {
  const cashAtTill = sale.condition === 'CONTADO' && !!sale.cashSession && sale.receivedIn?.kind === 'CASH';
  return outcome === ('RECIBIDA' satisfies GoodsOutcome) && !cashAtTill;
}

/** `POST /api/v1/sales/{id}/void`'s body; [goods] only when the void puts units back (`voidReturnsGoods`). */
export function voidBody(reason: string, goods?: NoteGoods): VoidSaleRequest {
  return {
    reason,
    ...(goods ? { goodsOutcome: goods.outcome } : {}),
    ...(goods?.reference.trim() ? { goodsReference: goods.reference.trim() } : {})
  };
}

/** What is wrong with a typed receipt number's length, counted trimmed and in characters as the database counts them. */
export function goodsReferenceProblem(text: string): 'minlength' | 'maxlength' | null {
  const length = [...text.trim()].length;
  if (length === 0) return null;
  if (length < GOODS_REFERENCE_MIN) return 'minlength';
  return length > GOODS_REFERENCE_MAX ? 'maxlength' : null;
}

/**
 * The refund of a note on a cash sale: in cash at the till (the supervisor's co-signature, absent for the preview of UC-SAL-070,
 * which asks none) or to a bank account with its reference.
 */
export type NoteRefund =
  | { readonly form: 'EFECTIVO'; readonly coSignatureId?: string }
  | { readonly form: 'BANCO'; readonly bankAccountId: string; readonly reference: string };

/** The bank reference's shape (the server's `^[A-Za-z0-9/ -]{1,30}$`). */
export const REFERENCE_PATTERN = /^[A-Za-z0-9/ -]{1,30}$/;

/**
 * Whether the sale's page offers "Crear nota de crédito" for a cash sale (UC-SAL-036 A1, A2, A3): a cash sale of goods or services or
 * a customer's advance that takes one, to a holder of `sale_note.create`. The API decides.
 */
export function cashNoteOffered(sale: NoteSale, canCreate: boolean): boolean {
  return canCreate && sale.condition === 'CONTADO' && noteBlockOf(sale, 'NCV') === null;
}

/** The reasons a credit note on [kind] of sale takes (UC-SAL-036 A3): a customer's advance has no goods and is not annulled by a note. */
export function noteReasonsFor(kind: SaleResponse['kind'] | undefined): readonly SaleNoteReasonKind[] {
  return kind === 'ANTICIPO' ? SALE_NOTE_REASONS.filter((reason) => reason === 'DESCUENTO' || reason === 'ERROR') : SALE_NOTE_REASONS;
}

/**
 * The body of `POST /sale-notes/credit` (UC-SAL-036): the refund form is `SALDO` unless the header names a cash or bank refund. Under
 * `DEVOLUCION` a goods line sends the quantity returned and no amount (the server derives the credit), a service line its amount;
 * under `DESCUENTO` and `ERROR` every line sends its amount; `ANULACION` sends no lines (the whole open total, UC-SAL-036 E7).
 * Lines with nothing typed are left out. `rows` maps each sent line to the draft's index (the API's `lines[n]`). `goods` adds what
 * happened to the units taken back and the receipt's number, left out when blank (the server refuses both on a note that takes none).
 */
export function noteBody(header: NoteHeader, lines: readonly DraftNoteLine[]): { body: SaleNoteRequest; rows: number[] } {
  const base = {
    saleId: header.saleId,
    reasonKind: header.reasonKind,
    reason: header.reason.trim(),
    noteDate: header.noteDate,
    refundForm: header.refund?.form ?? ('SALDO' as 'SALDO' | 'EFECTIVO' | 'BANCO'),
    ...(header.refund?.form === 'EFECTIVO' && header.refund.coSignatureId ? { coSignatureId: header.refund.coSignatureId } : {}),
    ...(header.refund?.form === 'BANCO' ? { bankAccountId: header.refund.bankAccountId, reference: header.refund.reference } : {}),
    ...(header.goods ? { goodsOutcome: header.goods.outcome } : {}),
    ...(header.goods?.reference.trim() ? { goodsReference: header.goods.reference.trim() } : {})
  };
  if (header.reasonKind === 'ANULACION') return { body: base, rows: [] };
  const sent: SaleNoteLineRequest[] = [];
  const rows: number[] = [];
  lines.forEach((line, index) => {
    if (lineInputOf(line.kind, header.reasonKind) === 'QUANTITY') {
      if (line.quantity === null || line.quantity <= 0) return;
      sent.push({ saleLineNo: line.saleLineNo, quantityReturned: line.quantity });
    } else {
      if (line.amount === null || line.amount <= 0) return;
      sent.push({ saleLineNo: line.saleLineNo, amount: line.amount });
    }
    rows.push(index);
  });
  return { body: { ...base, lines: sent }, rows };
}

/** A problem of one typed line, as a message key of the form and its figures (cents and thousandths, formatted by the page). */
export interface LineProblem {
  readonly key: 'quantityAbove' | 'amountAbove' | 'quantityInvalid';
  readonly available: number;
}

/** What one line may take: a quantity not above what is left to return, an amount not above what is left to credit. */
export function lineProblem(
  room: LineRoom,
  reasonKind: SaleNoteReasonKind,
  quantity: number | null,
  amount: number | null
): LineProblem | null {
  if (lineInputOf(room.kind, reasonKind) === 'QUANTITY') {
    if (quantity === null || quantity === 0) return null;
    return quantity > room.availableQuantity ? { key: 'quantityAbove', available: room.availableQuantity } : null;
  }
  if (amount === null) return null;
  return amount > room.availableAmount ? { key: 'amountAbove', available: room.availableAmount } : null;
}

/**
 * What the note would credit: the sum of its lines (a goods return at its estimate), or, for `ANULACION`, every line's rest. The
 * header's total and what is compared with the sale's open balance (BR-SAL-040).
 */
export function creditTotal(rooms: readonly LineRoom[], reasonKind: SaleNoteReasonKind, drafts: readonly DraftNoteLine[]): number {
  if (reasonKind === 'ANULACION') return rooms.reduce((sum, room) => sum + room.availableAmount, 0);
  let total = 0;
  for (const draft of drafts) {
    const room = rooms.find((item) => item.lineNo === draft.saleLineNo);
    if (!room) continue;
    if (lineInputOf(room.kind, reasonKind) === 'QUANTITY') total += estimatedCredit(room, draft.quantity ?? 0);
    else total += Math.min(draft.amount ?? 0, room.availableAmount);
  }
  return total;
}

/** UC-SAL-036 E7: a total annulment credits every line's rest and the sale's whole open balance must cover it. */
export function annulmentFits(rooms: readonly LineRoom[], open: number): boolean {
  const rest = rooms.reduce((sum, room) => sum + room.availableAmount, 0);
  return rest > 0 && rest <= open;
}

/** The goods an annulment gives back to stock: the lines of goods with something left (a note of stock, BR-SAL-039). */
export function annulmentReturnsStock(rooms: readonly LineRoom[]): boolean {
  return rooms.some((room) => room.kind === 'PRODUCTO' && room.availableQuantity > 0);
}

/**
 * The draft row a refusal of a sent line names: `params.index` (0-based among the sent lines, UC-SAL-036 E6) through `rows`, else
 * `params.line`, the sale's line number, among the drafts. Null when it names none (the whole note).
 */
export function rowOfRefusal(
  rows: readonly number[],
  drafts: readonly Pick<DraftNoteLine, 'saleLineNo'>[],
  params: Readonly<Record<string, unknown>>
): number | null {
  const index = params['index'];
  if (typeof index === 'number' && rows[index] !== undefined) return rows[index];
  const line = params['line'];
  if (typeof line !== 'number') return null;
  const row = drafts.findIndex((draft) => draft.saleLineNo === line);
  return row < 0 ? null : row;
}

/** An API field path `lines[2].amount` as the sent line's index and the field name; null for another path. */
export function linePath(path: string): { index: number | null; field: string } {
  const match = /^lines\[(\d+)\]\.(\w+)$/.exec(path);
  return match ? { index: Number(match[1]), field: match[2] } : { index: null, field: path };
}

// ---- The debit note's request form (UC-SAL-037, slice 15d stage 5) --------------------------------------------------------------------

/** The reasons a debit note is requested for (UC-SAL-037): a mistake in the price or quantity, or an adjustment. */
export const DEBIT_NOTE_REASONS: readonly SaleNoteReasonKind[] = ['ERROR', 'AJUSTE'];

/**
 * Whether the sale's page offers "Crear nota de débito" (UC-SAL-037 E3, BR-SAL-041): a live, certified sale, cash or credit, of goods
 * or services, that is no asset sale, no advance, applied no advance and is not the consumer final's, to a holder of `sale_note.create`.
 * The API decides.
 */
export function debitNoteOffered(sale: NoteSale, canCreate: boolean): boolean {
  return canCreate && sale.kind === 'VENTA' && noteBlockOf(sale, 'NDV') === null;
}

/** A line the user typed: the amount charged on a sale line, IVA included, in cents. */
export interface DraftDebitLine {
  readonly saleLineNo: number;
  readonly amount: number | null;
}

/** The sale lines a debit note may charge: those that carry a credit (their base is above 0, UC-SAL-037). */
export function debitableLines(sale: Pick<SaleResponse, 'lines'>): { lineNo: number; net: number }[] {
  return (sale.lines ?? []).filter((line) => line.base > 0).map((line) => ({ lineNo: line.lineNo, net: line.base + line.vat }));
}

/**
 * The body of `POST /sale-notes/debit` (UC-SAL-037): the lines with an amount typed. There is no cap against the sale (a debit note
 * raises what is owed, BR-SAL-044 as revised). `rows` maps each sent line to the draft's index (the API's `lines[n]`).
 */
export function debitBody(
  header: { readonly saleId: string; readonly reasonKind: 'ERROR' | 'AJUSTE'; readonly reason: string; readonly noteDate: string },
  lines: readonly DraftDebitLine[]
): { body: SaleDebitNoteRequest; rows: number[] } {
  const sent: SaleDebitLineRequest[] = [];
  const rows: number[] = [];
  lines.forEach((line, index) => {
    if (line.amount === null || line.amount <= 0) return;
    sent.push({ saleLineNo: line.saleLineNo, amount: line.amount });
    rows.push(index);
  });
  return {
    body: { saleId: header.saleId, reasonKind: header.reasonKind, reason: header.reason.trim(), noteDate: header.noteDate, lines: sent },
    rows
  };
}

/** What the debit note would charge: the sum of the amounts typed. */
export function debitTotal(lines: readonly DraftDebitLine[]): number {
  return lines.reduce((sum, line) => sum + (line.amount !== null && line.amount > 0 ? line.amount : 0), 0);
}

/** A debit note's due date: its date plus the customer's credit days (UC-SAL-037), shown on the note's page. */
export function debitDueDate(noteDate: string, creditDays: number): string {
  return addDays(noteDate, Math.max(0, creditDays));
}

// ---- The whole return and the live figures (V344 N-109) ----------------------------------------------------------------------------

/** Whether "Devolver todo" and "Todas" fill the line: goods with units and money still to take back. */
export function returnable(room: LineRoom): boolean {
  return room.kind === 'PRODUCTO' && room.availableQuantity > 0 && room.availableAmount > 0;
}

/** What the note takes as typed: how many lines, how many units of goods (thousandths) and the credit (cents, IVA included). */
export function noteTally(
  rooms: readonly LineRoom[],
  reasonKind: SaleNoteReasonKind,
  drafts: readonly DraftNoteLine[]
): { lines: number; units: number; total: number } {
  const total = creditTotal(rooms, reasonKind, drafts);
  if (reasonKind === 'ANULACION') {
    const taken = rooms.filter((room) => room.availableAmount > 0);
    const units = taken.reduce((sum, room) => sum + (room.kind === 'PRODUCTO' ? room.availableQuantity : 0), 0);
    return { lines: taken.length, units, total };
  }
  let lines = 0;
  let units = 0;
  for (const draft of drafts) {
    const byQuantity = lineInputOf(draft.kind, reasonKind) === 'QUANTITY';
    const typed = (byQuantity ? draft.quantity : draft.amount) ?? 0;
    if (typed <= 0) continue;
    lines++;
    if (byQuantity) units += typed;
  }
  return { lines, units, total };
}

// ---- A note past its void term (UC-SAL-041) ----------------------------------------------------------------------------------------

/**
 * How a note that can no longer be cancelled is corrected: by the opposite note on its sale, while the sale's 60 days run and the sale
 * takes that note (never the consumer final's). Null when there is no advice.
 */
export function voidTermAdvice(
  note: { readonly type: SaleNoteType },
  sale: NoteSale & Pick<SaleResponse, 'saleDate'>,
  today: string
): { other: SaleNoteType; deadline: string } | null {
  if (windowClosed(sale.saleDate, today)) return null;
  const other: SaleNoteType = note.type === 'NCV' ? 'NDV' : 'NCV';
  const offered = other === 'NDV' ? debitNoteOffered(sale, true) : creditNoteOffered(sale, true) || cashNoteOffered(sale, true);
  return offered ? { other, deadline: noteDeadline(sale.saleDate) } : null;
}

// ---- The note buttons of a sale's page (V344 N-110) ----------------------------------------------------------------------------------

/** Why the sale's page disables a note button: the finder's block, or a cancellation that waits for the certifier. */
export type PageNoteBlock = NoteBlock | 'VOIDING';

/** A note button of the sale's page. `late`: the sale's 60 days have passed, and a note dated within them is still taken. */
export type PageNote =
  | { readonly state: 'hidden' }
  | { readonly state: 'ready'; readonly late: boolean }
  | { readonly state: 'blocked'; readonly block: PageNoteBlock };

/**
 * The button for a note of [type]: offered as `creditNoteOffered`, `cashNoteOffered` and `debitNoteOffered` say, else disabled with
 * `noteBlockOf`'s reason. Hidden without `sale_note.create`, for the consumer final (its own text says why, V344:R-74) and on an
 * annulled sale (its state says it).
 */
export function pageNoteOf(
  sale: NoteSale & Pick<SaleResponse, 'saleDate'>,
  type: SaleNoteType,
  canCreate: boolean,
  today: string
): PageNote {
  if (!canCreate || sale.receiver.idKind === 'CF' || sale.status === 'ANULADA') return { state: 'hidden' };
  if (sale.felStatus === 'ANULACION_PENDIENTE') return { state: 'blocked', block: 'VOIDING' };
  const offered = type === 'NDV' ? debitNoteOffered(sale, true) : creditNoteOffered(sale, true) || cashNoteOffered(sale, true);
  if (offered) return { state: 'ready', late: windowClosed(sale.saleDate, today) };
  const block = noteBlockOf(sale, type);
  return block ? { state: 'blocked', block } : { state: 'hidden' };
}

/** A line under the sale page's header: which note buttons it speaks of, and why. */
export interface PageNoteLine {
  readonly what: 'credit' | 'debit' | 'both';
  readonly reason: NoteBlock | 'LATE';
}

/** The lines of the two note buttons, one for both when they say the same. `VOIDING` is said once for every action, by the page. */
export function pageNoteLines(credit: PageNote, debit: PageNote): PageNoteLine[] {
  const reasonOf = (note: PageNote): PageNoteLine['reason'] | null => {
    if (note.state === 'ready') return note.late ? 'LATE' : null;
    return note.state === 'blocked' && note.block !== 'VOIDING' ? note.block : null;
  };
  const first = reasonOf(credit);
  const second = reasonOf(debit);
  if (first && first === second) return [{ what: 'both', reason: first }];
  return [...(first ? [{ what: 'credit' as const, reason: first }] : []), ...(second ? [{ what: 'debit' as const, reason: second }] : [])];
}

/**
 * The notes that keep a sale from being voided (UC-SAL-004 E20, BR-SAL-043), as `SaleService.requestVoid` reads them: authorised, or
 * cancelled with its returned goods kept in stock. A pending one does not.
 */
export function standingNoteNumbers(notes: readonly Pick<SaleNoteResponse, 'number' | 'status' | 'stockKept'>[]): string[] {
  return notes.filter((note) => note.status === 'AUTORIZADA' || (note.status === 'ANULADA' && note.stockKept)).map((note) => note.number);
}

// ---- What a note would post (V344 N-108, UC-SAL-035, UC-SAL-070) -------------------------------------------------------------------

/** One row of an entry as shown: the lines of one account and side summed (R-88: stored per line, shown grouped). */
export interface PostingRow {
  readonly accountId: string;
  readonly accountCode: string;
  readonly accountName: string;
  readonly debit: number;
  readonly credit: number;
}

/** The entry's lines summed by account and side, in the order each group first appears. */
export function groupEntry(lines: readonly SaleNoteEntryLine[]): PostingRow[] {
  const groups = new Map<string, PostingRow>();
  for (const line of lines) {
    const key = `${line.accountId}|${line.debit > 0 ? 'D' : 'C'}`;
    const row = groups.get(key);
    groups.set(key, row ? { ...row, debit: row.debit + line.debit, credit: row.credit + line.credit } : { ...line });
  }
  return [...groups.values()];
}

/** What of the figures shows where the money goes: the balance's split (BR-SAL-050) or the refund paid in cash or by the bank. */
export type PostingMoney =
  | { readonly kind: 'SPLIT'; readonly lowers: number; readonly owed: number }
  | { readonly kind: 'REFUND'; readonly form: 'EFECTIVO' | 'BANCO'; readonly amount: number }
  | { readonly kind: 'NONE' };

/**
 * A cash or bank refund lowers nothing and owes nothing (both figures answer 0, UC-SAL-070), so it shows what is paid back instead;
 * a debit note and a refusal before the split carry no figure.
 */
export function postingMoney(
  posting: Pick<SaleNotePostingResponse, 'balanceLowered' | 'refundOwed' | 'total'>,
  refundForm: SaleNoteResponse['refundForm']
): PostingMoney {
  if (refundForm === 'EFECTIVO' || refundForm === 'BANCO') return { kind: 'REFUND', form: refundForm, amount: posting.total };
  const { balanceLowered: lowers, refundOwed: owed } = posting;
  return lowers != null && owed != null ? { kind: 'SPLIT', lowers, owed } : { kind: 'NONE' };
}
