import type { AccountResponse, BankAccountRequest, BankAccountResponse } from '@bba/api';
import { fieldErrorKey } from '@bba/core';
import type { ComboOption } from '@bba/ui';

/** The account types of the glossary. */
export const ACCOUNT_TYPES = ['MONETARIA', 'AHORRO'] as const;
export type AccountType = (typeof ACCOUNT_TYPES)[number];

/** BR-TRE-002: digits, with spaces or dashes between them, as the bank prints it (the API's check). */
export function isAccountNumber(text: string): boolean {
  return /^[0-9]([0-9 -]{0,28}[0-9])?$/.test(text.trim());
}

/** BR-TRE-002: two numbers are the same whatever their spaces and dashes (the API's unique index compares them so). */
export function sameAccountNumber(a: string, b: string): boolean {
  return a.replace(/[ -]/g, '') === b.replace(/[ -]/g, '');
}

/** UC-TRE-001: the sortable fields, name ascending by default. */
export const SORTS = ['name', '-name', 'bankName', '-bankName'] as const;
export const DEFAULT_SORT = 'name';

/** The list's state as the URL holds it (`?q=&estado=activas&orden=bankName&pagina=2`). */
export interface ListUrl {
  readonly q?: string;
  readonly estado?: string;
  readonly orden?: string;
  readonly pagina?: string;
}

/** The state filter of the URL: `activas`, `inactivas`, or none. */
export const STATE_FILTERS = ['activas', 'inactivas'] as const;
export type StateFilter = (typeof STATE_FILTERS)[number];

export function stateFilterOf(estado: string | undefined): StateFilter | null {
  return (STATE_FILTERS as readonly string[]).includes(estado ?? '') ? (estado as StateFilter) : null;
}

export function sortOf(orden: string | undefined): string {
  return (SORTS as readonly string[]).includes(orden ?? '') ? orden! : DEFAULT_SORT;
}

export function pageOf(pagina: string | undefined): number {
  const page = Math.floor(Number(pagina));
  return Number.isFinite(page) && page >= 1 ? page : 1;
}

/** The query of `GET /bank-accounts` for the URL's state; an unknown value of the URL falls back to the default. */
export function listQuery(url: ListUrl, size: number): { q?: string; active?: boolean; sort: string; page: number; size: number } {
  const q = url.q?.trim().slice(0, 50) ?? '';
  const state = stateFilterOf(url.estado);
  return {
    ...(q ? { q } : {}),
    ...(state ? { active: state === 'activas' } : {}),
    sort: sortOf(url.orden),
    page: pageOf(url.pagina),
    size
  };
}

/** The ledger accounts a bank account may point to (BR-TRE-002): active posting accounts of the assets (family 1). */
export function ledgerOptions(accounts: readonly AccountResponse[]): ComboOption[] {
  return accounts
    .filter((account) => account.role === 'POSTING' && account.status === 'ACTIVE' && account.code.startsWith('1'))
    .map((account) => ({ value: account.id, code: account.code, label: account.name }));
}

/** The values the dialog edits. */
export interface BankAccountForm {
  readonly name: string;
  readonly bankName: string;
  /** BR-PAY-042: a code of the list of banks; null while none is picked. */
  readonly bankCode?: string | null;
  readonly accountType: AccountType;
  readonly accountNumber: string;
  readonly ledgerAccountId: string;
}

/** The body of a create (UC-TRE-003): every field, trimmed; the currency is the API's default (`GTQ`). */
export function createBody(form: BankAccountForm): BankAccountRequest {
  return {
    name: form.name.trim(),
    bankName: form.bankName.trim(),
    ...(form.bankCode ? { bankCode: form.bankCode } : {}),
    accountType: form.accountType,
    accountNumber: form.accountNumber.trim(),
    ledgerAccountId: form.ledgerAccountId
  };
}

/** The merge patch of a change (UC-TRE-004): only the fields that differ from [stored], trimmed; never null, never the currency. */
export function changeBody(stored: BankAccountResponse, form: BankAccountForm): BankAccountRequest {
  const next = createBody(form);
  const body: BankAccountRequest = {};
  if (next.name !== stored.name) body.name = next.name;
  if (next.bankName !== stored.bankName) body.bankName = next.bankName;
  if (next.bankCode && next.bankCode !== (stored.bankCode ?? null)) body.bankCode = next.bankCode;
  if (next.accountType !== stored.accountType) body.accountType = next.accountType;
  if (next.accountNumber !== stored.accountNumber) body.accountNumber = next.accountNumber;
  if (next.ledgerAccountId !== stored.ledgerAccount.id) body.ledgerAccountId = next.ledgerAccountId;
  return body;
}

/** Field error codes that read better with the field's own words (BR-TRE-002); the rest use the generic text of `core`. */
const OWN_TEXTS: Readonly<Record<string, readonly string[]>> = {
  accountNumber: ['NOT_UNIQUE', 'INVALID_FORMAT'],
  ledgerAccountId: ['NOT_UNIQUE', 'REFERENCE_NOT_ALLOWED', 'REFERENCE_INACTIVE', 'REFERENCE_NOT_FOUND']
};

/** The translation key of an API field error on a bank account's field. */
export function bankFieldErrorKey(field: string, code: string): string {
  return OWN_TEXTS[field]?.includes(code) ? `treasury.fieldErrors.${field}.${code}` : fieldErrorKey(code);
}
