/** UC-POS-023: the deposit states the page filters by; a deposit made before slice 14e is `PENDIENTE_CONCILIACION`. */
export const DEPOSIT_STATUSES = ['EN_TRANSITO', 'CONFIRMADO', 'PENDIENTE_CONCILIACION', 'ANULADO'] as const;
export type DepositStatus = (typeof DEPOSIT_STATUSES)[number];

/** The page's default and only paged size (UC-POS-023 answers at most 200). */
export const DEPOSITS_PAGE = 50;

/** The tag of a deposit's state, as the session's page shows it (sales' `CASH_DEPOSIT_TONE`). */
export const DEPOSIT_TONE: Record<string, 'warning' | 'success' | 'neutral' | 'info'> = {
  EN_TRANSITO: 'warning',
  CONFIRMADO: 'success',
  PENDIENTE_CONCILIACION: 'info',
  ANULADO: 'neutral'
};

/** BR-PER-008's warning and the page's age: a deposit in transit for more than this many days reads as late. */
export const LATE_DAYS = 3;

/** The status filter of the URL (`?estado=`): one known state, else the default (in transit). */
export function depositStatusOf(value: string | undefined): DepositStatus {
  return (DEPOSIT_STATUSES as readonly string[]).includes(value ?? '') ? (value as DepositStatus) : 'EN_TRANSITO';
}

/** UC-POS-021 step 2 (BR-POS-016): what the bank credited less the deposit; above zero an overage, below a shortage. */
export function confirmationDifference(credited: number, deposit: number): number {
  return credited - deposit;
}

/**
 * UC-POS-021 step 1: the credit lines a deposit may be confirmed from, the pending ones above zero, the nearest amount first, then
 * the earliest date and the line's position (a stable order).
 */
export function lineCandidates<
  T extends { readonly amount: number; readonly status: string; readonly date: string; readonly position: number }
>(lines: readonly T[], depositAmount: number): T[] {
  return lines
    .filter((line) => line.status === 'PENDIENTE' && line.amount > 0)
    .sort(
      (a, b) =>
        Math.abs(a.amount - depositAmount) - Math.abs(b.amount - depositAmount) || a.date.localeCompare(b.date) || a.position - b.position
    );
}

/**
 * UC-POS-021 A2: the deposits in transit a credit line may confirm, those meant for the line's bank account first, then the nearest
 * amount, then the oldest (the list's own order), then the id.
 */
export function depositCandidates<
  T extends {
    readonly id: string;
    readonly amount: number;
    readonly depositDate: string;
    readonly status: string;
    readonly bankAccount?: { readonly id: string } | null;
  }
>(deposits: readonly T[], bankAccountId: string, lineAmount: number): T[] {
  const own = (deposit: T) => (deposit.bankAccount?.id === bankAccountId ? 0 : 1);
  return deposits
    .filter((deposit) => deposit.status === 'EN_TRANSITO')
    .sort(
      (a, b) =>
        own(a) - own(b) ||
        Math.abs(a.amount - lineAmount) - Math.abs(b.amount - lineAmount) ||
        a.depositDate.localeCompare(b.depositDate) ||
        a.id.localeCompare(b.id)
    );
}

/**
 * UC-POS-021 A3 (BR-POS-016): two deposits the bank credited as one line; offered only when the line is exactly both amounts, so the
 * first's overage is the second's amount and the two difference lines net to zero.
 */
export function pairFits(lineAmount: number, first: number, second: number | null): boolean {
  return second !== null && first + second === lineAmount;
}

/** The reason both confirmations of a pair carry: the person's words, then both slips (A3 step 2). */
export function pairReason(reason: string, firstSlip: string, secondSlip: string): string {
  return `${reason.trim()} (${firstSlip} + ${secondSlip})`;
}
