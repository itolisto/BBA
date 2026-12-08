import type { QuoteRequest, QuoteResponse } from '@bba/api';
import { type StatusTone, parseQuantity } from '@bba/ui';
import { dateFilterOf, idFilterOf, pageOf, searchOf } from './sale-rules';

export type QuoteStatus = QuoteResponse['status'];

/** BR-SAL-030: the four states as read, in the order of the list's chips. */
export const QUOTE_STATUSES: readonly QuoteStatus[] = ['ABIERTA', 'VENCIDA', 'CONVERTIDA', 'ANULADA'];

/** The status tones of components.md, "Status tone table" (Quote). */
export const QUOTE_TONE: Readonly<Record<QuoteStatus, StatusTone>> = {
  ABIERTA: 'info',
  VENCIDA: 'warning',
  CONVERTIDA: 'success',
  ANULADA: 'neutral'
};

/** UC-SAL-020: the sortable fields; the quote date descending by default. */
export const QUOTE_SORTS = ['-quoteDate', 'quoteDate', '-number', 'number', '-total', 'total'] as const;
export const DEFAULT_QUOTE_SORT = '-quoteDate';

/** UC-SAL-022 E3: the validity's bounds and default, the prospect's and the reason's lengths. */
export const DEFAULT_VALIDITY_DAYS = 15;
export const MAX_VALIDITY_DAYS = 365;
export const PROSPECT_NAME_LENGTH = 200;
export const PROSPECT_CONTACT_LENGTH = 200;
export const CANCEL_REASON_LENGTH = 500;

export interface QuoteListUrl {
  readonly estado?: string;
  readonly cliente?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /quotes`. */
export interface QuoteQuery {
  status?: QuoteStatus[];
  customerId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

/** The chips of `?estado=ABIERTA,VENCIDA`, in the chips' order; an unknown state is dropped. */
export function quoteStatusFilterOf(estado: string | undefined): QuoteStatus[] {
  const asked = new Set((estado ?? '').split(','));
  return QUOTE_STATUSES.filter((status) => asked.has(status));
}

export function quoteSortOf(orden: string | undefined): string {
  return (QUOTE_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_QUOTE_SORT;
}

/** The query for the URL's state; a malformed value of the URL is left out (the API would refuse it, UC-SAL-020 E2). */
export function quoteListQuery(url: QuoteListUrl, size: number): QuoteQuery {
  const status = quoteStatusFilterOf(url.estado);
  const customer = idFilterOf(url.cliente);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = searchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(customer ? { customerId: customer } : {}),
    ...(from ? { from } : {}),
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: quoteSortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

/** BR-SAL-030, BR-SAL-031: a quote may be changed, cancelled or converted while it is open (or expired) and no live sale names it. */
export function quoteOpen(quote: Pick<QuoteResponse, 'status' | 'sale'>): boolean {
  return (quote.status === 'ABIERTA' || quote.status === 'VENCIDA') && !quote.sale;
}

/** The party a quote's form holds: a customer, or a prospect (name, optional NIT and contact). */
export type QuoteParty =
  | { readonly kind: 'customer'; readonly customerId: string }
  | { readonly kind: 'prospect'; readonly name: string; readonly nit: string; readonly contact: string };

export interface QuoteDraftHeader {
  readonly party: QuoteParty;
  readonly quoteDate: string;
  readonly validityDays: number;
  readonly branchId: string;
  readonly discount: number;
  readonly notes: string;
}

export interface QuoteDraftLine {
  readonly productId: string;
  readonly description: string;
  readonly quantity: string;
  readonly unitPrice: number;
}

/**
 * The body of `POST /quotes`, and of `PATCH /quotes/{id}` when [patch]: the edit page sends the whole quote, so the party is
 * replaced, the lines are replaced whole at the prices on screen, and empty notes are cleared (`null`) rather than left out.
 */
export function quoteBody(header: QuoteDraftHeader, lines: readonly QuoteDraftLine[], patch = false): QuoteRequest {
  const notes = header.notes.trim();
  const party = header.party;
  return {
    quoteDate: header.quoteDate,
    validityDays: header.validityDays,
    ...(party.kind === 'customer'
      ? { customerId: party.customerId }
      : {
          prospect: {
            name: party.name.trim(),
            ...(party.nit.trim() ? { nit: party.nit.trim() } : {}),
            ...(party.contact.trim() ? { contact: party.contact.trim() } : {})
          }
        }),
    branchId: header.branchId,
    discount: header.discount,
    ...(notes ? { notes } : patch ? { notes: null } : {}),
    lines: lines.map((line) => {
      const description = line.description.trim();
      return {
        productId: line.productId,
        ...(description ? { description } : {}),
        quantity: parseQuantity(line.quantity) ?? 0,
        unitPrice: line.unitPrice
      };
    })
  };
}

/**
 * UC-SAL-003 A13: the price a converted line proposes: the quoted one while the sale's date is not after the quote's `validUntil`,
 * else none (the page proposes the day's list price at the branch). Nothing is compared with the item's price here: the issue page
 * keeps the line's list price beside it, so a quoted price off it asks the supervisor as a typed one does (BR-SAL-023, the 15a
 * list's decision 3).
 */
export function convertedPrice(quotedPrice: number, validUntil: string, saleDate: string): number | null {
  return saleDate <= validUntil ? quotedPrice : null;
}
