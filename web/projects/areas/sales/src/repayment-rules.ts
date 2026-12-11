import type { CashShortageBalanceResponse, CashShortageRepaymentResponse } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/** A repayment's state (BR-POS-014). */
export type RepaymentStatus = CashShortageRepaymentResponse['status'];

/** A live repayment is green, a voided one neutral (as a deposit correction). */
export const REPAYMENT_TONE: Readonly<Record<RepaymentStatus, StatusTone>> = { REGISTRADO: 'success', ANULADO: 'neutral' };

/** UC-POS-017: the amount's ceiling on the wire; what the cashier owes bounds it first. */
export const MAX_REPAYMENT_AMOUNT = 1_000_000_000_000;
/** UC-POS-017 and UC-POS-019: the reason's length, one line. */
export const REPAYMENT_REASON_LENGTH = 500;

/**
 * UC-POS-017 (BR-POS-014): the cashiers a repayment may be recorded for by [me]: those who owe something now, never the recorder
 * (`POS_REPAYMENT_SAME_PERSON`), by name.
 */
export function repayableCashiers(
  balances: readonly Pick<CashShortageBalanceResponse, 'cashier' | 'balance'>[],
  me: string | null
): { readonly id: string; readonly name: string; readonly balance: number }[] {
  return balances
    .filter((row) => row.balance > 0 && row.cashier.id !== me)
    .map((row) => ({ id: row.cashier.id, name: row.cashier.name ?? row.cashier.id, balance: row.balance }))
    .sort((a, b) => a.name.localeCompare(b.name, 'es-GT') || a.id.localeCompare(b.id));
}

/**
 * UC-POS-019 (BR-APR-007, BR-POS-014): why [me] cannot void a live repayment, or null when they can: its author (`AUTHOR`) or its
 * debtor (`DEBTOR`); a voided one is not offered at all.
 */
export function repaymentVoidBar(
  repayment: Pick<CashShortageRepaymentResponse, 'status' | 'createdBy' | 'cashier'>,
  me: string | null
): 'AUTHOR' | 'DEBTOR' | null {
  if (repayment.createdBy.id === me) return 'AUTHOR';
  if (repayment.cashier.id === me) return 'DEBTOR';
  return null;
}

/** UC-POS-017's body from the dialog's draft: the amount in cents, the reason trimmed and left out when empty. */
export function repaymentBody(draft: {
  readonly cashierId: string;
  readonly sessionId: string;
  readonly amount: number;
  readonly reason: string;
  readonly costCenterId: string | null;
  readonly businessLineId: string | null;
  readonly projectId: string | null;
}): {
  cashierId: string;
  sessionId: string;
  amount: number;
  reason?: string;
  costCenterId?: string;
  businessLineId?: string;
  projectId?: string;
} {
  const reason = draft.reason.trim();
  return {
    cashierId: draft.cashierId,
    sessionId: draft.sessionId,
    amount: draft.amount,
    ...(reason ? { reason } : {}),
    ...(draft.costCenterId ? { costCenterId: draft.costCenterId } : {}),
    ...(draft.businessLineId ? { businessLineId: draft.businessLineId } : {}),
    ...(draft.projectId ? { projectId: draft.projectId } : {})
  };
}
