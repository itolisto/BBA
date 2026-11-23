import type { AccountResponse, BankAccountResponse, BankMovementRequest, BankMovementResponse, TrialBalanceRow } from '@bba/api';
import { fieldErrorKey } from '@bba/core';
import type { ComboOption, StatusTone } from '@bba/ui';

/** The four kinds of BR-TRE-004, the deposit first (the dialog's default). */
export const MOVEMENT_KINDS = ['DEPOSITO', 'NOTA_CREDITO_BANCARIA', 'NOTA_DEBITO_BANCARIA', 'TRANSFERENCIA'] as const;
export type MovementKind = (typeof MOVEMENT_KINDS)[number];

export const MOVEMENT_STATUSES = ['REGISTRADO', 'ANULADO'] as const;
export type MovementStatus = (typeof MOVEMENT_STATUSES)[number];

/** The status tones of components.md, "Status tone table". */
export const MOVEMENT_TONE: Readonly<Record<MovementStatus, StatusTone>> = { REGISTRADO: 'success', ANULADO: 'neutral' };

/** UC-TRE-005: the sortable fields, date descending by default. */
export const MOVEMENT_SORTS = ['-date', 'date', 'amount', '-amount'] as const;
export const DEFAULT_MOVEMENT_SORT = '-date';

/** The limits of UC-TRE-007 E2 and UC-TRE-008 E5. */
export const REFERENCE_LENGTH = 30;
export const CONCEPT_LENGTH = 200;
export const VOID_REASON_LENGTH = 200;
export const MAX_AMOUNT = 1_000_000_000_000;

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ISO = /^\d{4}-\d{2}-\d{2}$/;

/** The list's state as the URL holds it (`?cuenta=&tipo=DEPOSITO&estado=ANULADO&desde=&hasta=&orden=amount&pagina=2`). */
export interface MovementListUrl {
  readonly cuenta?: string;
  readonly tipo?: string;
  readonly estado?: string;
  readonly desde?: string;
  readonly hasta?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The query of `GET /bank-movements`. */
export interface MovementQuery {
  bankAccountId?: string;
  kind?: MovementKind[];
  status?: MovementStatus[];
  from?: string;
  to?: string;
  sort: string;
  page: number;
  size: number;
}

export function accountFilterOf(cuenta: string | undefined): string | null {
  return UUID.test(cuenta ?? '') ? cuenta! : null;
}

export function kindFilterOf(tipo: string | undefined): MovementKind | null {
  return (MOVEMENT_KINDS as readonly string[]).includes(tipo ?? '') ? (tipo as MovementKind) : null;
}

export function statusFilterOf(estado: string | undefined): MovementStatus | null {
  return (MOVEMENT_STATUSES as readonly string[]).includes(estado ?? '') ? (estado as MovementStatus) : null;
}

export function dateFilterOf(iso: string | undefined): string | null {
  return ISO.test(iso ?? '') ? iso! : null;
}

export function movementSortOf(orden: string | undefined): string {
  return (MOVEMENT_SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_MOVEMENT_SORT;
}

export function movementPageOf(pagina: string | undefined): number {
  const page = Math.floor(Number(pagina));
  return Number.isFinite(page) && page >= 1 ? page : 1;
}

/** The query for the URL's state; an unknown or malformed value of the URL is left out (the API would refuse it). */
export function movementListQuery(url: MovementListUrl, size: number): MovementQuery {
  const account = accountFilterOf(url.cuenta);
  const kind = kindFilterOf(url.tipo);
  const status = statusFilterOf(url.estado);
  const from = dateFilterOf(url.desde);
  const to = dateFilterOf(url.hasta);
  return {
    ...(account ? { bankAccountId: account } : {}),
    ...(kind ? { kind: [kind] } : {}),
    ...(status ? { status: [status] } : {}),
    ...(from ? { from } : {}),
    // `from` after `to` is refused by the API (UC-TRE-005 E2): the end is dropped until it makes sense.
    ...(to && !(from && from > to) ? { to } : {}),
    sort: movementSortOf(url.orden),
    page: movementPageOf(url.pagina),
    size
  };
}

/**
 * The column a movement's amount goes under for the bank account shown (UC-TRE-005 step 5): a deposit and a bank credit note bring
 * money in, a bank debit note takes it out, and a transfer leaves its sending account, so it is "Salida" unless the list shows its
 * receiving account ([shownAccountId] is the list's bank account filter, or null).
 */
export function sideOf(
  movement: Pick<BankMovementResponse, 'kind' | 'destinationBankAccount'>,
  shownAccountId: string | null
): 'in' | 'out' {
  switch (movement.kind) {
    case 'DEPOSITO':
    case 'NOTA_CREDITO_BANCARIA':
      return 'in';
    case 'NOTA_DEBITO_BANCARIA':
      return 'out';
    case 'TRANSFERENCIA':
      return shownAccountId !== null && movement.destinationBankAccount?.id === shownAccountId ? 'in' : 'out';
    default:
      return 'in';
  }
}

/** The values the record dialog edits, named like the API's fields. */
export interface MovementForm {
  readonly kind: MovementKind;
  readonly bankAccountId: string;
  readonly date: string;
  readonly amount: number;
  readonly bankReference: string;
  readonly concept: string;
  readonly counterpartAccountId: string | null;
  readonly destinationBankAccountId: string | null;
  readonly branchId: string | null;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly projectId: string | null;
}

/** The body of UC-TRE-007: only the fields of the kind (the other one is an unknown field, E2), texts trimmed, no empty dimension. */
export function recordBody(form: MovementForm): BankMovementRequest {
  const body: BankMovementRequest = {
    kind: form.kind,
    bankAccountId: form.bankAccountId,
    date: form.date,
    amount: form.amount,
    bankReference: form.bankReference.trim(),
    concept: form.concept.trim()
  };
  if (form.kind === 'TRANSFERENCIA') {
    if (form.destinationBankAccountId) body.destinationBankAccountId = form.destinationBankAccountId;
  } else if (form.counterpartAccountId) {
    body.counterpartAccountId = form.counterpartAccountId;
  }
  if (form.branchId) body.branchId = form.branchId;
  if (form.costCenterId) body.costCenterId = form.costCenterId;
  if (form.businessLineId) body.businessLineId = form.businessLineId;
  if (form.projectId) body.projectId = form.projectId;
  return body;
}

/**
 * The other account of a deposit or a bank note (BR-TRE-005): active posting accounts, leaving out the ledger account of every bank
 * account of the company, active or not. The system roles' accounts are left to the API, which names the refusal.
 */
export function counterpartOptions(accounts: readonly AccountResponse[], bankLedgerIds: ReadonlySet<string>): ComboOption[] {
  return accounts
    .filter((account) => account.role === 'POSTING' && account.status === 'ACTIVE' && !bankLedgerIds.has(account.id))
    .map((account) => ({ value: account.id, code: account.code, label: account.name }));
}

/** The bank accounts a movement can be recorded on: the active ones (BR-TRE-004). */
export function bankOptions(accounts: readonly BankAccountResponse[]): ComboOption[] {
  return accounts
    .filter((account) => account.active)
    .map((account) => ({ value: account.id, code: account.ledgerAccount.code, label: `${account.name} · ${account.bankName}` }));
}

/** A transfer's receiving account (BR-TRE-004): another active bank account of the company. */
export function destinationOptions(accounts: readonly BankAccountResponse[], sourceId: string | null): ComboOption[] {
  return bankOptions(accounts.filter((account) => account.id !== sourceId));
}

/** Field error codes that read better in the movement's own words; the rest use the generic text of `core`. */
const OWN_TEXTS: Readonly<Record<string, readonly string[]>> = {
  counterpartAccountId: ['REFERENCE_NOT_ALLOWED', 'REFERENCE_INACTIVE'],
  bankAccountId: ['REFERENCE_INACTIVE'],
  destinationBankAccountId: ['REFERENCE_INACTIVE', 'NOT_ALLOWED_VALUE'],
  amount: ['OUT_OF_RANGE']
};

/** The translation key of an API field error on a movement's field. */
export function movementFieldErrorKey(field: string, code: string): string {
  return OWN_TEXTS[field]?.includes(code) ? `treasury.movementErrors.${field}.${code}` : fieldErrorKey(code);
}

/** The trial balance's closing balances (UC-FIN-001 at level 6), by account code: debit less credit. */
export function balancesByCode(rows: readonly Pick<TrialBalanceRow, 'code' | 'closingDebit' | 'closingCredit'>[]): Map<string, number> {
  return new Map(rows.map((row) => [row.code, row.closingDebit - row.closingCredit]));
}

/** A bank account's balance: its ledger account's; an account with no row in the trial balance has moved nothing this year. */
export function bankBalance(balances: ReadonlyMap<string, number>, ledgerCode: string): number {
  return balances.get(ledgerCode) ?? 0;
}
