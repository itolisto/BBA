import type { AssociationPostingLine, AssociationPostingRequest, AssociationPostingResponse } from '@bba/api';

/** The three kinds of movement the queue lists (UC-ASO-080): a savings record, a manual payment, an applied lot. */
export const POSTING_KINDS = ['SAVING', 'PAYMENT', 'LOT'] as const;
export type PostingKind = (typeof POSTING_KINDS)[number];

export const POSTING_READ = 'association_entry.read';
export const POSTING_POST = 'association_entry.post';
export const POSTING_VOID = 'association_entry.void';

/** The two tabs of the queue and the state each one asks the API for (`?vista=`). */
export type PostingView = 'pendientes' | 'contabilizadas';
export const viewOf = (value: string | null | undefined): PostingView => (value === 'contabilizadas' ? 'contabilizadas' : 'pendientes');
export const stateOf = (view: PostingView): 'UNPOSTED' | 'POSTED' => (view === 'contabilizadas' ? 'POSTED' : 'UNPOSTED');

/** The kind a query value names, or null for none or an unknown one. */
export const kindOf = (value: string | null | undefined): PostingKind | null =>
  (POSTING_KINDS as readonly string[]).includes(value ?? '') ? (value as PostingKind) : null;

/** The field of the post's body (UC-ASO-081) that names each line's account; a capital line has none: it is fixed. */
export type AccountField = keyof AssociationPostingRequest;
const FIELD_OF_ROLE: Record<string, AccountField> = {
  SAVINGS_ORDINARY: 'ordinaryAccountId',
  SAVINGS_EXTRAORDINARY: 'extraordinaryAccountId',
  EMPLOYER_CONTRIBUTION: 'employerAccountId',
  INTEREST: 'interestAccountId',
  COUNTERPART: 'counterpartAccountId'
};

/** The body field of a line the poster may change, or null for a fixed line (a payment's or a lot's capital) or an unknown role. */
export function fieldOf(line: Pick<AssociationPostingLine, 'role' | 'fixed'>): AccountField | null {
  if (line.fixed || !line.role) return null;
  return FIELD_OF_ROLE[line.role] ?? null;
}

/** The lines of a proposal the poster chooses an account for, in the order the entry lists them, one per field. */
export function editableLines(lines: readonly AssociationPostingLine[]): { line: AssociationPostingLine; field: AccountField }[] {
  const seen = new Set<AccountField>();
  const found: { line: AssociationPostingLine; field: AccountField }[] = [];
  for (const line of lines) {
    const field = fieldOf(line);
    if (field && !seen.has(field)) {
      seen.add(field);
      found.push({ line, field });
    }
  }
  return found;
}

/**
 * The body of a post: accounts only, never an amount, a date or a capital account (the server refuses them as unknown fields).
 * Only the fields of lines the movement has, each with the account chosen, an empty choice left out (the server then asks for it).
 */
export function postingBody(
  lines: readonly AssociationPostingLine[],
  chosen: Readonly<Partial<Record<AccountField, string | null>>>
): AssociationPostingRequest {
  const body: Record<string, string> = {};
  for (const { field } of editableLines(lines)) {
    const account = chosen[field];
    if (account) body[field] = account;
  }
  return body as AssociationPostingRequest;
}

/** The sum of one side of a proposal: debits and credits must be equal (BR-ASO-029). */
export function sideTotal(lines: readonly AssociationPostingLine[], side: 'DEBIT' | 'CREDIT'): number {
  return lines.filter((line) => line.side === side).reduce((sum, line) => sum + line.amount, 0);
}

/** Why "Anular contabilización" is off for a posted movement, or that it is on: the poster never voids (BR-APR-007). */
export type PostingVoidState = 'NONE' | 'OK' | 'AUTHOR';
export function voidStateOf(movement: Pick<AssociationPostingResponse, 'state' | 'postedBy'>, me: string | null): PostingVoidState {
  if (movement.state !== 'POSTED') return 'NONE';
  return movement.postedBy && movement.postedBy === me ? 'AUTHOR' : 'OK';
}

/** The longest reason the API keeps (UC-ASO-082). */
export const POSTING_REASON_LENGTH = 200;

/** The last [count] months up to [current] (`YYYY-MM`), newest first: the month filter's choices. */
export function recentMonths(current: string, count: number): string[] {
  const [year, number] = current.split('-').map(Number);
  return Array.from({ length: count }, (_, step) => {
    const index = year * 12 + (number - 1) - step;
    return `${Math.floor(index / 12)}-${String((index % 12) + 1).padStart(2, '0')}`;
  });
}

/** Why the server refuses an account the poster named (`NOT_ALLOWED_VALUE`'s `reason`, BR-ASO-029), each with a text under `association.ledger.post.accountReason`. */
export const ACCOUNT_REASONS = [
  'GROUP',
  'DIMENSION_REQUIRED',
  'SYSTEM_ROLE',
  'SUBLEDGER',
  'BANK_ACCOUNT',
  'LOAN_RECEIVABLE',
  'SAME_ACCOUNT'
] as const;

/** The translation key of the reason a field error carries, or null when it is no `NOT_ALLOWED_VALUE` with a known reason (the generic text then stands). */
export function accountReasonKey(error: { code: string; params?: Record<string, unknown> }): string | null {
  if (error.code !== 'NOT_ALLOWED_VALUE') return null;
  const reason = String(error.params?.['reason'] ?? '');
  return (ACCOUNT_REASONS as readonly string[]).includes(reason) ? `association.ledger.post.accountReason.${reason}` : null;
}
