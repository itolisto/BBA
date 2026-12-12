import type { ExpenseReportRequest, PettyCashVoucherRequest, PettyCashVoucherResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';
import { type DocActionState, HIDDEN_ACTION, sortIn, statusesOf } from '../list-rules';
import { idFilterOf, orderPageOf, searchOf } from '../order-rules';

/**
 * Slice 14c-3 (UC-PAY-049, UC-PAY-065..067, UC-PAY-043 of a fund, BR-PAY-048): a petty-cash voucher as the web reads the URL, builds
 * the bodies and decides which actions to offer. The API decides again on each.
 */
export type VoucherStatus = PettyCashVoucherResponse['status'];
export type VoucherDocumentKind = PettyCashVoucherResponse['documentKind'];

export const VOUCHER_STATUSES: readonly VoucherStatus[] = ['ABIERTO', 'EN_REPOSICION', 'REPUESTO', 'DESCARTADO'];
export const VOUCHER_DOCUMENT_KINDS: readonly VoucherDocumentKind[] = ['RECIBO', 'FACTURA'];

export const VOUCHER_TONE: Readonly<Record<VoucherStatus, StatusTone>> = {
  ABIERTO: 'warning',
  EN_REPOSICION: 'info',
  REPUESTO: 'success',
  DESCARTADO: 'neutral'
};

/** UC-PAY-049: the sortable fields; the voucher's date descending by default. */
export const VOUCHER_SORTS = ['-voucherDate', 'voucherDate', 'amount', '-amount'] as const;
export const DEFAULT_VOUCHER_SORT = '-voucherDate';

export const VOUCHER_DESCRIPTION_LENGTH = 200;
export const VOUCHER_DOCUMENT_REF_LENGTH = 60;
export const VOUCHER_ISSUER_LENGTH = 120;
export const VOUCHER_NIT_LENGTH = 20;
export const VOUCHER_REASON_LENGTH = 500;
export const MAX_VOUCHER_AMOUNT = 1_000_000_000_000;
/** UC-PAY-043: a fund's report holds 1 to 100 vouchers. */
export const MAX_REPORT_VOUCHERS = 100;

/** The list's state as the URL holds it (`?estado=&fondo=&q=&orden=&pagina=`; `estado=todos` for every status). */
export interface VoucherListUrl {
  readonly estado?: string;
  readonly fondo?: string;
  readonly q?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface VoucherListQuery {
  status?: VoucherStatus[];
  fundId?: string;
  q?: string;
  sort: string;
  page: number;
  size: number;
}

/** UC-PAY-049's query for the URL's state; a malformed value is left out. */
export function voucherListQuery(url: VoucherListUrl, size: number): VoucherListQuery {
  const status = statusesOf(VOUCHER_STATUSES, url.estado);
  const fund = idFilterOf(url.fondo);
  const q = searchOf(url.q);
  return {
    ...(status.length > 0 ? { status } : {}),
    ...(fund ? { fundId: fund } : {}),
    ...(q ? { q } : {}),
    sort: sortIn(VOUCHER_SORTS, DEFAULT_VOUCHER_SORT, url.orden),
    page: orderPageOf(url.pagina),
    size
  };
}

/** The voucher form's values. */
export interface DraftVoucher {
  readonly voucherDate: string;
  readonly documentKind: VoucherDocumentKind;
  readonly documentRef: string;
  readonly issuerName: string;
  readonly issuerNit: string;
  readonly description: string;
  readonly accountId: string | null;
  readonly branchId: string | null;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly projectId: string | null;
  readonly amount: number | null;
}

/** Whether the voucher can be sent: what the API requires, so the page says it before. */
export function voucherComplete(draft: DraftVoucher): boolean {
  return (
    draft.description.trim() !== '' &&
    draft.documentRef.trim() !== '' &&
    draft.accountId !== null &&
    draft.branchId !== null &&
    draft.amount !== null &&
    draft.amount >= 1 &&
    draft.amount <= MAX_VOUCHER_AMOUNT
  );
}

/** UC-PAY-065's body: texts trimmed, the empty optional fields left out. */
export function voucherBody(fundId: string, draft: DraftVoucher): PettyCashVoucherRequest {
  const issuer = draft.issuerName.trim();
  const nit = draft.issuerNit.trim();
  return {
    fundId,
    voucherDate: draft.voucherDate,
    documentKind: draft.documentKind,
    documentRef: draft.documentRef.trim(),
    ...(issuer ? { issuerName: issuer } : {}),
    ...(nit ? { issuerNit: nit } : {}),
    description: draft.description.trim(),
    accountId: draft.accountId as string,
    branchId: draft.branchId as string,
    ...(draft.costCenterId ? { costCenterId: draft.costCenterId } : {}),
    ...(draft.businessLineId ? { businessLineId: draft.businessLineId } : {}),
    ...(draft.projectId ? { projectId: draft.projectId } : {}),
    amount: draft.amount as number
  };
}

/** A voucher's page: only an open voucher is discarded, by the fund's custodian (UC-PAY-066; the API checks who). */
export function voucherActionsOf(
  voucher: Pick<PettyCashVoucherResponse, 'status'>,
  can: (code: string) => boolean
): { discard: DocActionState } {
  return { discard: voucher.status === 'ABIERTO' && can('petty_cash.operate') ? { show: true, barred: false } : HIDDEN_ACTION };
}

/** The total of the picked vouchers, in cents. */
export function pickedTotal(vouchers: readonly Pick<PettyCashVoucherResponse, 'id' | 'amount'>[], picked: ReadonlySet<string>): number {
  return vouchers.reduce((sum, voucher) => (picked.has(voucher.id) ? sum + voucher.amount : sum), 0);
}

/** The earliest date the report may take (UC-PAY-043): the latest of the picked vouchers' dates, or null when none is picked. */
export function pickedMinDate(
  vouchers: readonly Pick<PettyCashVoucherResponse, 'id' | 'voucherDate'>[],
  picked: ReadonlySet<string>
): string | null {
  let latest: string | null = null;
  for (const voucher of vouchers) {
    if (picked.has(voucher.id) && (latest === null || voucher.voucherDate > latest)) latest = voucher.voucherDate;
  }
  return latest;
}

/** What the fund's ledger holds beyond the picked vouchers; negative when the report would take more than the box has (E9). */
export function balanceAfter(ledgerBalance: number, total: number): number {
  return ledgerBalance - total;
}

/** UC-PAY-043's body for a fund: its picked vouchers, in the table's order. */
export function fundReportBody(
  fundId: string,
  reportDate: string,
  vouchers: readonly Pick<PettyCashVoucherResponse, 'id'>[],
  picked: ReadonlySet<string>
): ExpenseReportRequest {
  return { fundId, reportDate, voucherIds: vouchers.filter((voucher) => picked.has(voucher.id)).map((voucher) => voucher.id) };
}
