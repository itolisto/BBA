import type { StatusTone } from '@bba/ui';

/** What a month's contribution payment pays (BR-PRL-035): the IGSS with INTECAP, or the IRTRA. */
export const CONTRIBUTION_KINDS = ['IGSS', 'IRTRA'] as const;
export type ContributionKind = (typeof CONTRIBUTION_KINDS)[number];

export const CONTRIBUTION_STATUSES = ['PAGADO', 'ANULADO'] as const;
export type ContributionStatus = (typeof CONTRIBUTION_STATUSES)[number];

export const CONTRIBUTION_STATUS_TONE: Readonly<Record<ContributionStatus, StatusTone>> = {
  PAGADO: 'success',
  ANULADO: 'danger'
};

/** The concepts a payment pays, by kind (BR-TAX-017, BR-TAX-019). */
export const CONTRIBUTION_CONCEPTS = ['IGSS_LABORAL', 'IGSS_PATRONAL', 'INTECAP', 'IRTRA'] as const;

/** The `YYYY-MM` of the month before [today] (an ISO date), the month most often paid. */
export function previousMonth(today: string): string {
  const [year, month] = today.split('-').map(Number);
  return month === 1 ? `${year - 1}-12` : `${year}-${String(month - 1).padStart(2, '0')}`;
}

/** The last [count] months up to [today]'s, newest first, as `YYYY-MM`. */
export function monthChoices(today: string, count = 24): string[] {
  const [year, month] = today.split('-').map(Number);
  return Array.from({ length: count }, (_, back) => {
    const index = year * 12 + (month - 1) - back;
    return `${Math.floor(index / 12)}-${String((index % 12) + 1).padStart(2, '0')}`;
  });
}

/** `YYYY-MM` as `MM/YYYY`, the way a month is shown. */
export function monthLabel(month: string): string {
  const [year, mm] = month.split('-');
  return `${mm}/${year}`;
}

/** Whether a payment can still be voided: only a `PAGADO` one (UC-PRL-032). */
export function isPaid(status: string): boolean {
  return status === 'PAGADO';
}
