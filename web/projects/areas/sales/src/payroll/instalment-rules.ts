import type { PayrollInstalmentItem } from '@bba/api';
import type { StatusTone } from '@bba/ui';

/** A sale's state among the payroll instalments (UC-SAL-047, BR-PRL-034). */
export type InstalmentState = PayrollInstalmentItem['state'];

export const INSTALMENT_STATES: readonly InstalmentState[] = ['DEDUCIENDO', 'SIN_EXPEDIENTE', 'SALDADA'];

/** Being deducted is the normal state; a sale with no labour file is a warning (nothing is taken until human resources opens one). */
export const INSTALMENT_TONE: Readonly<Record<InstalmentState, StatusTone>> = {
  DEDUCIENDO: 'info',
  SIN_EXPEDIENTE: 'warning',
  SALDADA: 'success'
};

/** UC-SAL-048 E3 and BR-PRL-014: the number of instalments a plan may have. */
export const MIN_INSTALMENTS = 5;
export const MAX_INSTALMENTS = 24;

/** The months the page offers: the six before the current one, it, and the next two, as `YYYY-MM`, latest first. */
export function instalmentMonths(today: string): string[] {
  const [year, month] = today.split('-').map(Number);
  const out: string[] = [];
  for (let shift = 2; shift >= -6; shift--) {
    const index = year * 12 + (month - 1) + shift;
    out.push(`${Math.floor(index / 12)}-${String((index % 12) + 1).padStart(2, '0')}`);
  }
  return out;
}

/** Whether an ISO date is a pay period's end: the 15th or the month's last day (BR-PRL-014). */
export function isPeriodEnd(iso: string): boolean {
  const [year, month, day] = iso.split('-').map(Number);
  if (!year || !month || !day) return false;
  return day === 15 || day === new Date(Date.UTC(year, month, 0)).getUTCDate();
}

/** The plan's change is allowed to touch the first period only while nothing is deducted. */
export function canMoveFirstPeriod(item: Pick<PayrollInstalmentItem, 'deducted'>): boolean {
  return item.deducted === 0;
}
