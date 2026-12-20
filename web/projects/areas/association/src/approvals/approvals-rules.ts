import type { CreditApprovalItem } from '@bba/api';
import { CREDIT_APPROVE, CREDIT_APPROVE_UNLIMITED, SEAT_CODE } from '../loans/request-rules';

/** The two kinds of row "Autorizaciones de crédito" lists (UC-ASO-055); S5 adds the exceptions. */
export const APPROVAL_KINDS = ['CREDIT', 'RELEASE'] as const;
export type ApprovalKind = (typeof APPROVAL_KINDS)[number];

/** The sorts the list accepts (UC-ASO-055); the default is the oldest opened first. */
export const APPROVAL_SORTS = ['openedAt', '-openedAt', 'folio', '-folio', 'amount', '-amount'] as const;
export const DEFAULT_APPROVAL_SORT = 'openedAt';

/** Every code that opens the page: the two credit codes and the three seat codes (UC-ASO-055). */
export const DECIDING_CODES: readonly string[] = [CREDIT_APPROVE, CREDIT_APPROVE_UNLIMITED, ...Object.values(SEAT_CODE)];

/** Why a row is not the caller's to take: the engine's three bars and the two the list itself explains (UC-ASO-055 A1..A4). */
export type WhyNot = 'SUBMITTER' | 'EDITOR' | 'VALIDATOR' | 'AUTHORITY' | 'SEAT';

/**
 * The reason the caller is offered no decision on a row, or null when they may decide. The engine's bar comes first (`barredAs`: the
 * request's analyst or filer, the quote's authors, the credit's approver, the first signer asking for the second signature); a row
 * with no bar and no decision is the Junta's credit seen by a Gerencia approver, or a release whose seats the caller holds all
 * signed or never held.
 */
export function whyNot(item: Pick<CreditApprovalItem, 'kind' | 'mayDecide' | 'barredAs'>): WhyNot | null {
  if (item.mayDecide) return null;
  if (item.barredAs) return item.barredAs;
  return item.kind === 'RELEASE' ? 'SEAT' : 'AUTHORITY';
}

/** The seat a person signs as: the only one they may, or the one chosen when they may sign as several (UC-ASO-050). */
export const defaultSeat = (seats: readonly string[]): string | null => (seats.length === 1 ? seats[0] : null);

/** The kind a query value names, or null for none or an unknown one. */
export const kindOf = (value: string | null | undefined): ApprovalKind | null =>
  (APPROVAL_KINDS as readonly string[]).includes(value ?? '') ? (value as ApprovalKind) : null;
