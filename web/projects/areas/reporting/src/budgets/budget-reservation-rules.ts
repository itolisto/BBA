import type { BudgetReservationResponse, CreateBudgetReservationRequest } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/** A reservation's states (BR-REP-033): `LIBERADA` is final; "settled" is never stored (its document posted, not voided). */
export type ReservationStatus = 'PENDIENTE' | 'LIBERADA';
export const RESERVATION_STATUSES: readonly ReservationStatus[] = ['PENDIENTE', 'LIBERADA'];

/** The tone of each state (components.md, "Status tone table"): a pending reservation still counts as Comprometido. */
export const RESERVATION_TONE: Record<ReservationStatus, StatusTone> = {
  PENDIENTE: 'warning',
  LIBERADA: 'neutral'
};

/** The documents a reservation may name that the form offers (UC-REP-042): an order or an invoice still to come. */
export const RESERVATION_DOCUMENTS = ['PURCHASE_ORDER', 'SUPPLIER_INVOICE'] as const;
export type ReservationDocument = (typeof RESERVATION_DOCUMENTS)[number];

/** UC-REP-042 E2: a reference of 1 to 80 characters; an amount of 1 cent to Q30 000 000 000.00. */
export const REFERENCE_LENGTH = 80;
export const MAX_AMOUNT = 3_000_000_000_000;

/** The families whose cells are on the debit side (BR-REP-014, BR-REP-028): the only ones a reservation may name. */
export const DEBIT_FAMILIES = ['ASSET', 'COST', 'EXPENSE'] as const;

/** BR-REP-033: a reservation is released by its creator or a holder of `budget.approve`, while it is `PENDIENTE`. */
export function mayRelease(
  reservation: Pick<BudgetReservationResponse, 'status' | 'createdBy'>,
  me: string | null,
  can: (permission: string) => boolean
): boolean {
  return reservation.status === 'PENDIENTE' && (can('budget.approve') || (me !== null && reservation.createdBy.id === me));
}

/** What the form holds, as the user typed it. */
export interface ReservationDraft {
  readonly year: number;
  readonly month: number | null;
  readonly accountId: string | null;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly amount: number | null;
  readonly reference: string;
  readonly documentType: ReservationDocument | null;
  readonly documentId: string | null;
}

/** Whether the draft can be sent: a month, an account, an amount in range and a reference of 1 to 80 characters. */
export function draftReady(draft: ReservationDraft): boolean {
  const reference = draft.reference.trim();
  return (
    draft.month !== null &&
    draft.accountId !== null &&
    draft.amount !== null &&
    draft.amount >= 1 &&
    draft.amount <= MAX_AMOUNT &&
    reference.length >= 1 &&
    reference.length <= REFERENCE_LENGTH &&
    (draft.documentType === null) === (draft.documentId === null)
  );
}

/** UC-REP-042's body: the reference trimmed, an empty dimension left out, the document only when both parts are there. */
export function reservationBody(draft: ReservationDraft): CreateBudgetReservationRequest {
  return {
    year: draft.year,
    month: draft.month ?? 0,
    cell: {
      accountId: draft.accountId ?? '',
      costCenterId: draft.costCenterId ?? null,
      businessLineId: draft.businessLineId ?? null
    },
    amount: draft.amount ?? 0,
    reference: draft.reference.trim(),
    ...(draft.documentType && draft.documentId ? { document: { type: draft.documentType, id: draft.documentId } } : {})
  };
}

/** A list's state as the URL holds it (`?anio=2026&mes=3&estado=PENDIENTE`): a known value, else none. */
export function statusOf(text: string | undefined): ReservationStatus | null {
  return (RESERVATION_STATUSES as readonly string[]).includes(text ?? '') ? (text as ReservationStatus) : null;
}

export function monthOf(text: string | undefined): number | null {
  const month = /^\d{1,2}$/.test(text ?? '') ? Number(text) : 0;
  return month >= 1 && month <= 12 ? month : null;
}

/** The month the form starts on: the current one when it falls in the year asked, else January. */
export function startMonth(year: number, today: string): number {
  return Number(today.slice(0, 4)) === year ? Number(today.slice(5, 7)) : 1;
}
