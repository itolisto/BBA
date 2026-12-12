import type { SupplierRegularisationRequest, SupplierRegularisationResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';
import { type DocActionState, authorBarred, sortIn, statusesOf } from '../list-rules';
import { dateFilterOf, idFilterOf, orderPageOf, searchOf } from '../order-rules';

/**
 * Slice 14d-2 (UC-PAY-054..059, BR-PAY-051, BR-PAY-052): the supplier's regularisation notes, as the web reads the URL, builds the
 * body and decides which actions to offer. The API decides again on every one.
 */
export type RegularisationStatus = SupplierRegularisationResponse['status'];
export type RegularisationKind = SupplierRegularisationResponse['kind'];

export const REGULARISATION_STATUSES: readonly RegularisationStatus[] = ['PENDIENTE_APROBACION', 'CONTABILIZADA', 'RECHAZADA', 'ANULADA'];
export const REGULARISATION_KINDS: readonly RegularisationKind[] = ['CARGO', 'ABONO'];

export const REGULARISATION_TONE: Readonly<Record<RegularisationStatus, StatusTone>> = {
  PENDIENTE_APROBACION: 'warning',
  CONTABILIZADA: 'success',
  RECHAZADA: 'danger',
  ANULADA: 'neutral'
};

/** UC-PAY-057: `noteDate`, `number` and `amount`; the date newest first by default. */
export const REGULARISATION_SORTS = ['-noteDate', 'noteDate', '-number', 'number', '-amount', 'amount'] as const;
export const DEFAULT_REGULARISATION_SORT = '-noteDate';

export const REGULARISATION_REASON_LENGTH = 500;
export const MAX_REGULARISATION_AMOUNT = 1_000_000_000_000;
export const FIRST_REGULARISATION_DATE = '2026-01-01';

/** The list's state as the URL holds it (`?estado=&tipo=&proveedor=&desde=&hasta=&q=&orden=&pagina=`). */
export interface RegularisationListUrl {
  readonly estado?: string;
  readonly tipo?: string;
  readonly proveedor?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface RegularisationQuery {
  status?: RegularisationStatus[];
  kind?: RegularisationKind;
  supplierId?: string;
  from?: string;
  to?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

export function regularisationKindOf(tipo: string | undefined): RegularisationKind | null {
  return (REGULARISATION_KINDS as readonly string[]).includes(tipo ?? '') ? (tipo as RegularisationKind) : null;
}

/** The query for the URL's state; a malformed value is left out, an inverted range keeps only its start. */
export function regularisationListQuery(url: RegularisationListUrl, size: number): RegularisationQuery {
  const status = statusesOf(REGULARISATION_STATUSES, url.estado);
  const kind = regularisationKindOf(url.tipo);
  const supplier = idFilterOf(url.proveedor);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  const q = searchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(kind ? { kind } : {}),
    ...(supplier ? { supplierId: supplier } : {}),
    ...(from ? { from } : {}),
    ...(to && !(from && from > to) ? { to } : {}),
    ...(q ? { q } : {}),
    sort: sortIn(REGULARISATION_SORTS, DEFAULT_REGULARISATION_SORT, url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** The dialog's fields (UC-PAY-054 step 1); the dimensions are asked only for what the account requires. */
export interface DraftRegularisation {
  readonly supplierId: string;
  readonly kind: RegularisationKind;
  readonly noteDate: string;
  readonly branchId: string;
  readonly accountId: string;
  readonly amount: number;
  readonly reason: string;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly projectId: string | null;
}

/** UC-PAY-054's body: the reason trimmed on one line, a dimension left empty not sent. */
export function regularisationBody(draft: DraftRegularisation): SupplierRegularisationRequest {
  return {
    supplierId: draft.supplierId,
    kind: draft.kind,
    noteDate: draft.noteDate,
    branchId: draft.branchId,
    accountId: draft.accountId,
    amount: draft.amount,
    reason: draft.reason.replace(/\s+/g, ' ').trim(),
    ...(draft.costCenterId ? { costCenterId: draft.costCenterId } : {}),
    ...(draft.businessLineId ? { businessLineId: draft.businessLineId } : {}),
    ...(draft.projectId ? { projectId: draft.projectId } : {})
  };
}

export interface RegularisationActions {
  readonly approve: DocActionState;
  readonly reject: DocActionState;
  readonly void: DocActionState;
}

/**
 * UC-PAY-055, UC-PAY-056: "Aprobar" and "Rechazar" on a pending note for who holds `supplier_regularisation.approve`, disabled for its
 * requester (BR-APR-002); UC-PAY-059: "Anular" on a posted note for who holds `supplier_regularisation.void`, disabled for its
 * requester (BR-APR-007) and while a payment holds it (`held` above 0, BR-PAY-052: the payment is voided or rejected first).
 */
export function regularisationActionsOf(
  note: Pick<SupplierRegularisationResponse, 'status' | 'requestedBy' | 'held'>,
  me: string | null,
  can: (permission: string) => boolean
): RegularisationActions {
  const requester = note.requestedBy.id;
  const decide = authorBarred(note.status === 'PENDIENTE_APROBACION', 'supplier_regularisation.approve', requester, me, can);
  const voided = authorBarred(note.status === 'CONTABILIZADA', 'supplier_regularisation.void', requester, me, can);
  return {
    approve: decide,
    reject: decide,
    void: voided.show && note.held > 0 ? { show: true, barred: true } : voided
  };
}

/** Why "Anular" is disabled, said once under the actions: a payment holds the note (BR-PAY-052) or its requester is the user (BR-APR-007). */
export function regularisationVoidNote(
  note: Pick<SupplierRegularisationResponse, 'held' | 'requestedBy'>,
  me: string | null,
  action: DocActionState
): 'HELD' | 'AUTHOR' | null {
  if (!action.show || !action.barred) return null;
  return note.held > 0 ? 'HELD' : me !== null && me === note.requestedBy.id ? 'AUTHOR' : null;
}
