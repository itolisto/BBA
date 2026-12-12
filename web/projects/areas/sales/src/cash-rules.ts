import type { AbstractControl, ValidationErrors } from '@angular/forms';
import type {
  CashDepositCorrectionRequest,
  CashDepositCorrectionResponse,
  CashSessionDeposit,
  CashSessionResponse,
  CashTerminalResponse,
  CloseCashSessionRequest,
  PriceTier
} from '@bba/api';
import { type StatusTone, parseQuantity } from '@bba/ui';
import { dateFilterOf, idFilterOf, pageOf, tierPrice } from './sale-rules';

export type CashSessionStatus = CashSessionResponse['status'];
export type CashDepositStatus = CashSessionDeposit['status'];

/** UC-POS-001 A1: the statuses a session filter offers, in the order of their life. */
export const CASH_SESSION_STATUSES: readonly CashSessionStatus[] = ['ABIERTA', 'EN_REVISION', 'CERRADA'];

/** The design system's tone table (components.md): an open session is live, one in review waits for a person, a closed one settled. */
export const CASH_SESSION_TONE: Readonly<Record<CashSessionStatus, StatusTone>> = {
  ABIERTA: 'success',
  EN_REVISION: 'warning',
  CERRADA: 'neutral'
};

/**
 * A deposit is posted at once and waits for the bank reconciliation (increment 10); a voided one is reversed (UC-POS-006). Since
 * slice 14e a new deposit waits in transit for treasury's confirmation (UC-POS-021, BR-POS-015).
 */
export const CASH_DEPOSIT_TONE: Readonly<Record<CashDepositStatus, StatusTone>> = {
  PENDIENTE_CONCILIACION: 'info',
  EN_TRANSITO: 'warning',
  CONFIRMADO: 'success',
  ANULADO: 'neutral'
};

/** UC-POS-001: the sortable fields, default the newest opening first. */
export const CASH_SESSION_SORTS = ['-openedAt', 'openedAt', '-number', 'number'] as const;
export const DEFAULT_CASH_SESSION_SORT = '-openedAt';

/** UC-POS-003 E2: the float, 0 to Q1,000,000.00. */
export const MAX_OPENING_FLOAT = 100_000_000;
/** UC-POS-005 E2: the count, 0 to Q1,000,000,000.00. */
export const MAX_COUNTED_CASH = 100_000_000_000;
/** UC-POS-004 E2: the slip's reference, 1 to 30 letters, digits, dashes, slashes and spaces. */
export const SLIP_REFERENCE_LENGTH = 30;
export const SLIP_REFERENCE_PATTERN = /^[A-Za-z0-9/ -]+$/;
/** UC-POS-005: the close's notes; UC-POS-006: the void's reason; UC-POS-007: the review's reason. */
export const CLOSE_NOTES_LENGTH = 500;
export const DEPOSIT_VOID_REASON_LENGTH = 500;
export const REVIEW_REASON_LENGTH = 500;
/** UC-POS-009 E3: the company's cash-difference limit, 0 to Q1,000,000,000.00; Q100.00 until it sets one (BR-POS-007). */
export const MAX_DIFFERENCE_LIMIT = 100_000_000_000;
export const DEFAULT_DIFFERENCE_LIMIT = 10_000;

/**
 * BR-POS-002 (the 7d fix round, M1 (a)): what a deposit may take, the documents' cash: the cash sales and cash receipts less the
 * deposits, without the float, which stays in the drawer. May be below 0 (a counted document voided after its cash was deposited).
 */
export function availableToDeposit(
  session: Pick<CashSessionResponse, 'cashSales' | 'cashReceipts' | 'deposits'> & Partial<Pick<CashSessionResponse, 'status' | 'toDeposit'>>
): number {
  // UC-POS-004 A3 (2026-11-26): a closed session deposits what remains, as the API computes it ("Por depositar").
  if (session.status === 'CERRADA') return Math.max(0, session.toDeposit ?? 0);
  return session.cashSales + session.cashReceipts - session.deposits;
}

/**
 * UC-POS-004 A3: a closed session with something left to deposit takes a deposit from its cashier or from who reads every session
 * and operates cash (the API decides).
 */
export function depositsAfterClose(
  session: Pick<CashSessionResponse, 'status' | 'toDeposit' | 'cashier'>,
  me: string | null,
  supervises: boolean,
  operates: boolean
): boolean {
  return session.status === 'CERRADA' && (session.toDeposit ?? 0) > 0 && operates && (session.cashier.id === me || supervises);
}

/** BR-POS-007: a difference whose absolute value is above the company's limit waits for a second person's review. */
export function needsReview(difference: number | null, limit: number): boolean {
  return difference !== null && Math.abs(difference) > limit;
}

/**
 * UC-POS-007 E4: who may not review a close in review: its cashier (`CASHIER`) or who counted it (`COUNTER`, a supervisor's close
 * of an orphaned session, BR-POS-008); null for anyone else.
 */
export function reviewBar(session: Pick<CashSessionResponse, 'cashier' | 'closedBy'>, me: string | null): 'CASHIER' | 'COUNTER' | null {
  if (me === null) return null;
  if (session.cashier.id === me) return 'CASHIER';
  return session.closedBy?.id === me ? 'COUNTER' : null;
}

/** A slip reference the server accepts once trimmed (UC-POS-004 E2). */
export function slipReferenceValid(text: string): boolean {
  const trimmed = text.trim();
  return trimmed.length > 0 && trimmed.length <= SLIP_REFERENCE_LENGTH && SLIP_REFERENCE_PATTERN.test(trimmed);
}

/** What a difference is (BR-POS-006): the drawer balances, is short or is over. */
export type DifferenceKind = 'balanced' | 'shortage' | 'overage';

export function differenceKind(difference: number): DifferenceKind {
  return difference === 0 ? 'balanced' : difference < 0 ? 'shortage' : 'overage';
}

/** UC-POS-001 step 5: a shortage in the error tone, an overage in the warning tone, "Cuadra" at 0. */
export const DIFFERENCE_TONE: Readonly<Record<DifferenceKind, StatusTone>> = {
  balanced: 'success',
  shortage: 'danger',
  overage: 'warning'
};

/** The count less the expected cash (BR-POS-006), or null while nothing is counted. */
export function differenceOf(counted: number | null, expected: number): number | null {
  return counted === null ? null : counted - expected;
}

/** BR-POS-003: the change to give, never below 0; null while no cash received is typed. */
export function changeOf(tendered: number | null, total: number): number | null {
  return tendered === null ? null : Math.max(0, tendered - total);
}

/** The cash received covers the total (UC-SAL-003 E2: `cashTendered` at least the total). */
export function tenderedCovers(tendered: number | null, total: number): boolean {
  return tendered !== null && tendered >= total;
}

/** The URL of "Sesiones de caja" (UC-POS-001 A1), as the router hands it to the page. */
export interface CashSessionListUrl {
  readonly sucursal?: string;
  readonly cajero?: string;
  readonly estado?: string;
  readonly desde?: string;
  readonly hasta?: string;
  /** BR-POS-013 (slice 15b stage 4): who bears a closed session's shortage, `CASHIER` or `COMPANY`. */
  readonly cargo?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface CashSessionQuery {
  readonly branchId?: string;
  readonly cashierId?: string;
  readonly status?: CashSessionStatus[];
  readonly from?: string;
  readonly to?: string;
  readonly shortageBearer?: ShortageBearer;
  readonly sort: string;
  readonly page: number;
  readonly size: number;
}

/** BR-POS-013 (slice 15b stage 4): who bears a closed session's shortage. */
export type ShortageBearer = 'CASHIER' | 'COMPANY';
export const SHORTAGE_BEARERS: readonly ShortageBearer[] = ['CASHIER', 'COMPANY'];

export function bearerFilterOf(cargo: string | undefined): ShortageBearer | null {
  return SHORTAGE_BEARERS.find((bearer) => bearer === cargo) ?? null;
}

export function cashStatusFilterOf(estado: string | undefined): CashSessionStatus | null {
  return CASH_SESSION_STATUSES.find((status) => status === estado) ?? null;
}

export function cashSortOf(orden: string | undefined): string {
  return (CASH_SESSION_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_CASH_SESSION_SORT;
}

/** The API query of the URL: only valid values reach it, so an edited link never answers `QUERY_PARAM_INVALID`. */
export function cashSessionListQuery(url: CashSessionListUrl, size: number): CashSessionQuery {
  const branch = idFilterOf(url.sucursal);
  const cashier = idFilterOf(url.cajero);
  const status = cashStatusFilterOf(url.estado);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const bearer = bearerFilterOf(url.cargo);
  const ordered = from && to && from > to ? { from: to, to: from } : { from, to };
  return {
    ...(branch ? { branchId: branch } : {}),
    ...(cashier ? { cashierId: cashier } : {}),
    ...(status ? { status: [status] } : {}),
    ...(ordered.from ? { from: ordered.from } : {}),
    ...(ordered.to ? { to: ordered.to } : {}),
    ...(bearer ? { shortageBearer: bearer } : {}),
    sort: cashSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

/**
 * UC-POS-003 step 1: the branches a new session may open at, without those where the user already has one open; the one proposed is
 * the branch of the user's last session when it is still offered, else the only one offered, else none.
 */
export function openBranchChoice<T extends { readonly value: string }>(
  branches: readonly T[],
  openBranchIds: readonly string[],
  lastBranchId: string | null
): { options: T[]; proposed: string | null } {
  const options = branches.filter((branch) => !openBranchIds.includes(branch.value));
  const proposed = options.find((option) => option.value === lastBranchId)?.value ?? (options.length === 1 ? options[0].value : null);
  return { options, proposed };
}

/** The body of a close (UC-POS-005 step 2): the dimensions and notes only with a difference, the notes trimmed. */
export function closeBody(draft: {
  readonly countedCash: number;
  readonly expectedCash: number;
  readonly notes: string;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly projectId: string | null;
}): CloseCashSessionRequest {
  const notes = draft.notes.trim();
  const different = draft.countedCash !== draft.expectedCash;
  return {
    countedCash: draft.countedCash,
    expectedCash: draft.expectedCash,
    ...(notes ? { notes } : {}),
    ...(different && draft.costCenterId ? { costCenterId: draft.costCenterId } : {}),
    ...(different && draft.businessLineId ? { businessLineId: draft.businessLineId } : {}),
    ...(different && draft.projectId ? { projectId: draft.projectId } : {})
  };
}

/** The money a session's documents voided while open handed back (UC-POS-002 A1) or after the close (A3), for the page's notes. */
export function voidedDocuments(session: Pick<CashSessionResponse, 'sales' | 'receipts'>): { whileOpen: number; afterClose: number } {
  const documents = [
    ...(session.sales ?? []).map((sale) => ({ voided: sale.status === 'ANULADA', after: sale.voidedAfterClose })),
    ...(session.receipts ?? []).map((receipt) => ({ voided: receipt.status === 'ANULADO', after: receipt.voidedAfterClose }))
  ];
  return {
    whileOpen: documents.filter((document) => document.voided && !document.after).length,
    afterClose: documents.filter((document) => document.voided && document.after).length
  };
}

/** One line of the counter's ticket ("Punto de venta"): a product, its quantity (thousandths) and its tier price (cents). */
export interface TicketLine {
  readonly productId: string;
  readonly quantity: number;
  readonly unitPrice: number;
}

/**
 * The counter adds a product to the ticket (prototype `addIndex38`, BR-INV-006): a product already on it adds to its line's quantity,
 * re-priced at the tier of the summed quantity; a new one goes last. [price] gives the tier price of a quantity, or null when the
 * product has none (the line then keeps its price, or is not added).
 */
export function addToTicket(
  lines: readonly TicketLine[],
  productId: string,
  quantity: number,
  price: (quantity: number) => number | null
): TicketLine[] {
  const index = lines.findIndex((line) => line.productId === productId);
  if (index >= 0) {
    const summed = lines[index].quantity + quantity;
    return lines.map((line, at) => (at === index ? { productId, quantity: summed, unitPrice: price(summed) ?? line.unitPrice } : line));
  }
  const unitPrice = price(quantity);
  return unitPrice === null ? [...lines] : [...lines, { productId, quantity, unitPrice }];
}

/** The tier price of a quantity for a product with its tiers, else its base price (UC-SAL-003 A9). */
export function priceFor(
  tiers: readonly PriceTier[] | null | undefined,
  basePrice: number | null | undefined,
  branchPrice?: number | null
): (quantity: number) => number | null {
  // Slice 12d (BR-INV-024): the branch's own price, whatever the quantity, replaces the tiers there.
  return (quantity) => branchPrice ?? tierPrice(tiers, quantity) ?? basePrice ?? null;
}

/**
 * The counter's stock check at add (P2 of the 7d parity check, the prototype's L10886): the summed quantity of a goods line fits the
 * branch's stock; unknown stock (no detail, no `stock.read`, a service) is not checked here, the server decides (`INV_INSUFFICIENT_STOCK`).
 */
export function stockCovers(available: number | null, summed: number): boolean {
  return available === null || summed <= available;
}

/** "Cantidad" of the counter, typed with up to three decimals, as thousandths above 0; null when not a quantity. */
export function counterQuantity(text: string): number | null {
  const value = parseQuantity(text);
  return value === null || value < 1 ? null : value;
}

/** P6: the label key of a field the counter sends (`lines[2].quantity` is a line's quantity), or null for one it does not name. */
export function counterFieldLabel(field: string): string | null {
  const name = field.replace(/^lines\[\d+\]\./, '').replace(/^receivedIn\./, '');
  return ['customerId', 'productId', 'quantity', 'branchId', 'bankAccountId'].includes(name) ? name : null;
}

// --- 10a-2: the corrections of a closed session's deposits (UC-POS-010, UC-POS-011, BR-POS-009) ---------------------------------

export type CorrectionKind = CashDepositCorrectionResponse['kind'];
export type CorrectionStatus = CashDepositCorrectionResponse['status'];

/** "¿Qué hizo el banco?": another account (only for `bank.read`), less or nothing, more. */
export const CORRECTION_KINDS: readonly CorrectionKind[] = ['OTRA_CUENTA', 'FALTANTE', 'SOBRANTE'];

/** The design system's tone table: a live correction posted, a voided one reversed. */
export const CORRECTION_TONE: Readonly<Record<CorrectionStatus, StatusTone>> = { REGISTRADA: 'success', ANULADA: 'neutral' };

/** UC-POS-010 E3: the reason, 1 to 500 on one line; the amount, 1 cent to Q10,000,000,000.00. */
export const CORRECTION_REASON_LENGTH = 500;
export const MAX_CORRECTION_AMOUNT = 1_000_000_000_000;

/** The live corrections of a deposit, newest first as the API lists them. */
export function liveCorrections(deposit: Pick<CashSessionDeposit, 'corrections'>): CashDepositCorrectionResponse[] {
  return (deposit.corrections ?? []).filter((correction) => correction.status === 'REGISTRADA');
}

/**
 * BR-POS-009 (UC-POS-010 E8): what a new correction of [kind] may take. Another account or a shortage takes at most what the deposit
 * still credits its own account (`credited`); an overage at most the deposit's amount less its live overages. Never below 0.
 */
export function correctionAvailable(
  deposit: Pick<CashSessionDeposit, 'amount' | 'credited' | 'corrections'>,
  kind: CorrectionKind
): number {
  if (kind !== 'SOBRANTE') return Math.max(0, deposit.credited);
  const overages = liveCorrections(deposit)
    .filter((correction) => correction.kind === 'SOBRANTE')
    .reduce((sum, correction) => sum + correction.amount, 0);
  return Math.max(0, deposit.amount - overages);
}

/** What `credited` becomes once a correction of [kind] and [amount] posts (the dialog says it before sending). */
export function creditedAfter(credited: number, kind: CorrectionKind, amount: number): number {
  return kind === 'SOBRANTE' ? credited + amount : credited - amount;
}

/**
 * UC-POS-002 (10a-2): "Corregir depósito" on a live deposit of a closed session, for who reads every session and operates cash;
 * the session's cashier sees it too, disabled with the reason (E5), as a deposit's author sees its void (the 7d precedent).
 */
export function correctionOffered(
  session: Pick<CashSessionResponse, 'status' | 'cashier'>,
  deposit: Pick<CashSessionDeposit, 'status'>,
  me: string | null,
  supervises: boolean
): boolean {
  return session.status === 'CERRADA' && deposit.status === 'PENDIENTE_CONCILIACION' && (supervises || session.cashier.id === me);
}

/**
 * UC-POS-010 E5 (BR-POS-009 as revised, the user's decision of 2026-11-27): who may not record a correction of a deposit: the
 * session's cashier (`CASHIER`), or whoever recorded the deposit (`DEPOSIT_AUTHOR`: an after-close deposit's supervisor); null for
 * anyone else. The cashier comes first, as the server checks it before the deposit's author.
 */
export function correctionBar(
  session: Pick<CashSessionResponse, 'cashier'>,
  deposit: Pick<CashSessionDeposit, 'createdBy'>,
  me: string | null
): 'CASHIER' | 'DEPOSIT_AUTHOR' | null {
  if (me === null) return null;
  if (session.cashier.id === me) return 'CASHIER';
  return deposit.createdBy === me ? 'DEPOSIT_AUTHOR' : null;
}

/**
 * UC-POS-011 E4, E5: who may not void a live correction: its author (`AUTHOR`, BR-APR-007) or the session's cashier (`CASHIER`,
 * BR-POS-009); null for anyone else. The author comes first, as the server checks the cashier first only for another person.
 */
export function correctionVoidBar(
  session: Pick<CashSessionResponse, 'cashier'>,
  correction: Pick<CashDepositCorrectionResponse, 'createdBy'>,
  me: string | null
): 'AUTHOR' | 'CASHIER' | null {
  if (me === null) return null;
  if (correction.createdBy.id === me) return 'AUTHOR';
  return session.cashier.id === me ? 'CASHIER' : null;
}

/** The body of a correction from the session's page (UC-POS-010 step 2): the other account only for `OTRA_CUENTA`, the dimensions given. */
export function correctionBody(draft: {
  readonly kind: CorrectionKind;
  readonly amount: number;
  readonly reason: string;
  readonly targetBankAccountId: string | null;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly projectId: string | null;
}): CashDepositCorrectionRequest {
  const difference = draft.kind !== 'OTRA_CUENTA';
  return {
    kind: draft.kind,
    amount: draft.amount,
    reason: oneLine(draft.reason),
    ...(!difference && draft.targetBankAccountId ? { targetBankAccountId: draft.targetBankAccountId } : {}),
    ...(difference && draft.costCenterId ? { costCenterId: draft.costCenterId } : {}),
    ...(difference && draft.businessLineId ? { businessLineId: draft.businessLineId } : {}),
    ...(difference && draft.projectId ? { projectId: draft.projectId } : {})
  };
}

/**
 * A reason the API keeps on one line (UC-POS-010 E3, UC-POS-011 E3): trimmed, each line break or other control character (a tab
 * pasted into the input) one space, so the server's `INVALID_FORMAT` is never met from the page.
 */
export function oneLine(text: string): string {
  return text.replace(/[\u0000-\u001f\u007f]+/g, ' ').trim();
}

export type CashTerminalStatus = CashTerminalResponse['status'];

/** Slice 15b (BR-POS-010): an active terminal can take a session; an inactive one is kept with its history. */
export const CASH_TERMINAL_TONE: Readonly<Record<CashTerminalStatus, StatusTone>> = { ACTIVA: 'success', INACTIVA: 'neutral' };

/** UC-POS-013: a terminal's code, 1 to 20 of A-Z, 0-9 and dashes, and its name, 1 to 60 characters. */
export const TERMINAL_CODE_MAX = 20;
export const TERMINAL_NAME_MAX = 60;
export const TERMINAL_CODE_PATTERN = /^[A-Z0-9-]{1,20}$/;

/** Whether [text], trimmed and in capitals as it is sent, is a terminal code (BR-POS-010). */
export function terminalCodeValid(text: string): boolean {
  return TERMINAL_CODE_PATTERN.test(text.trim().toUpperCase());
}

/** The code field's check, said in its own words; an empty field is the required check's. */
export function terminalCodeValidator(control: AbstractControl<string>): ValidationErrors | null {
  const text = control.value.trim();
  if (text === '' || terminalCodeValid(text)) return null;
  return { server: { key: 'sales.terminals.codeInvalid', params: {} } };
}
