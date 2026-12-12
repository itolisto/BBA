import type { PettyCashFundRequest, PettyCashFundResponse } from '@bba/api';
import { type StatusTone, formatMoney } from '@bba/ui';

/**
 * Slice 14c-3 (UC-TRE-032..035, BR-TRE-019): a petty-cash fund as the web reads the URL, builds the bodies and decides which actions
 * to offer. The API decides again on each.
 */
export type FundStatus = PettyCashFundResponse['status'];

export const FUND_STATUSES: readonly FundStatus[] = ['ACTIVO', 'CERRADO'];

export const FUND_TONE: Readonly<Record<FundStatus, StatusTone>> = {
  ACTIVO: 'success',
  CERRADO: 'neutral'
};

/** A voucher's status tone, for the fund page's read-only list of them (UC-PAY-049). */
export const VOUCHER_TONE: Readonly<Record<string, StatusTone>> = {
  ABIERTO: 'warning',
  EN_REPOSICION: 'info',
  REPUESTO: 'success',
  DESCARTADO: 'neutral'
};

/** UC-TRE-032: `name` and `amount`; the name ascending by default. */
export const FUND_SORTS = ['name', '-name', 'amount', '-amount'] as const;
export const DEFAULT_FUND_SORT = 'name';

export const FUND_NAME_LENGTH = 120;
export const MAX_FUND_AMOUNT = 1_000_000_000_000;

/** The list's state as the URL holds it (`?estado=ACTIVO&orden=-amount&pagina=2`; `estado=todos` for both statuses). */
export interface FundListUrl {
  readonly estado?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

export interface FundListQuery {
  status?: FundStatus;
  sort: string;
  page: number;
  size: number;
}

/** No `estado`: the active funds, the ones people work with; `todos` lists the closed ones too. */
export function fundStatusOf(estado: string | undefined): FundStatus | null {
  if (estado === undefined) return 'ACTIVO';
  return (FUND_STATUSES as readonly string[]).includes(estado) ? (estado as FundStatus) : null;
}

export function fundListQuery(url: FundListUrl, size: number): FundListQuery {
  const status = fundStatusOf(url.estado);
  const sort = (FUND_SORTS as readonly string[]).includes(url.orden ?? '') ? url.orden! : DEFAULT_FUND_SORT;
  const page = Math.floor(Number(url.pagina));
  return { ...(status ? { status } : {}), sort, page: Number.isFinite(page) && page >= 1 ? page : 1, size };
}

/** The dialog's fields. */
export interface FundForm {
  readonly name: string;
  readonly accountId: string;
  readonly branchId: string;
  readonly custodianUserId: string;
  readonly amount: number;
}

/** UC-TRE-034's body: the name trimmed. */
export function fundCreateBody(form: FundForm): PettyCashFundRequest {
  return {
    name: form.name.trim(),
    accountId: form.accountId,
    branchId: form.branchId,
    custodianUserId: form.custodianUserId,
    amount: form.amount
  };
}

/** UC-TRE-035's merge patch: only what changed (the account and the branch never do). Empty when nothing did. */
export function fundChangeBody(
  current: PettyCashFundResponse,
  form: Pick<FundForm, 'name' | 'custodianUserId' | 'amount'>
): PettyCashFundRequest {
  const name = form.name.trim();
  return {
    ...(name !== current.name ? { name } : {}),
    ...(form.custodianUserId !== current.custodian.id ? { custodianUserId: form.custodianUserId } : {}),
    ...(form.amount !== current.amount ? { amount: form.amount } : {})
  };
}

/** The refusals' params that are cents (`balance`, `open`, `available`, `amount`, `total`), as the money the text shows. */
export function moneyParams(params: Record<string, unknown>): Record<string, unknown> {
  const shaped = { ...params };
  for (const name of ['balance', 'open', 'available', 'amount', 'total']) {
    if (typeof shaped[name] === 'number') shaped[name] = formatMoney(shaped[name] as number);
  }
  return shaped;
}

/** What the box lacks of its authorised amount: the most a restoring payment may put back (BR-PAY-048). */
export function fundLacks(fund: Pick<PettyCashFundResponse, 'amount' | 'ledgerBalance'>): number {
  return Math.max(0, fund.amount - fund.ledgerBalance);
}

/** Why a fund cannot be closed now (UC-TRE-035 E5, E6), or null when it can: a balance is emptied by a manual entry first. */
export function closeBlock(fund: Pick<PettyCashFundResponse, 'status' | 'ledgerBalance' | 'openVouchers'>): 'balance' | 'open' | null {
  if (fund.status !== 'ACTIVO') return null;
  if (fund.ledgerBalance !== 0) return 'balance';
  return fund.openVouchers > 0 ? 'open' : null;
}

export interface FundActions {
  /** "Editar" and "Cerrar fondo", for who holds `petty_cash.configure`, while the fund is active. */
  readonly edit: boolean;
  readonly close: boolean;
  /** "Nuevo comprobante" is the custodian's alone (UC-PAY-065); the page offers it to who holds `petty_cash.operate`. */
  readonly record: boolean;
  /** "Reponer" (UC-PAY-043 of a fund) and "Restituir" (UC-PAY-060 with a `FONDO` line) go to purchasing's forms. */
  readonly replenish: boolean;
  readonly restore: boolean;
}

export function fundActionsOf(
  fund: Pick<PettyCashFundResponse, 'status' | 'ledgerBalance' | 'amount' | 'openVouchers'>,
  can: (permission: string) => boolean
): FundActions {
  const active = fund.status === 'ACTIVO';
  return {
    edit: active && can('petty_cash.configure'),
    close: active && can('petty_cash.configure'),
    record: active && can('petty_cash.operate'),
    replenish: active && fund.openVouchers > 0 && can('expense_report.create'),
    restore: active && fundLacks(fund) > 0 && can('payment.prepare')
  };
}
