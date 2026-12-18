import type { ApiError } from '@bba/core';
import type { StatusTone } from '@bba/ui';
import { formatDate, formatMoney } from '@bba/ui';
import { ownPaper } from '../changes/changes-rules';
import type {
  ApplicationStatus,
  Benefit,
  BenefitAccount,
  BenefitApplication,
  BenefitOpening,
  CashBenefit,
  OpeningStatus,
  PayMethod
} from './benefits-models';

/** The openings' tones: a decision waits for a second person, then it is made (UC-PRL-061..063). */
export const OPENING_TONE: Readonly<Record<OpeningStatus, StatusTone>> = { PENDIENTE: 'warning', APROBADO: 'success', RECHAZADO: 'danger' };

/** The applications' tones (UC-PRL-067..072): waiting, authorised for Treasury, paid, refused, voided. */
export const APPLICATION_TONE: Readonly<Record<ApplicationStatus, StatusTone>> = {
  PENDIENTE: 'warning',
  AUTORIZADA: 'info',
  PAGADA: 'success',
  RECHAZADA: 'danger',
  ANULADA: 'neutral'
};

/** The limits UC-PRL-061, UC-PRL-067, UC-PRL-071 and UC-PRL-072 check, so the forms refuse what the API would. */
export const BENEFIT_LIMITS = {
  maxAmount: 1_000_000_000,
  maxDays: 1_000_000,
  reference: { min: 3, max: 160 },
  reason: 500,
  transferReference: { min: 3, max: 40 },
  chequeNumber: /^\d{1,20}$/
} as const;

const ISO = /^(\d{4})-(\d{2})-(\d{2})$/;

function parts(iso: string): [number, number, number] {
  const match = ISO.exec(iso);
  if (!match) throw new Error(`not an ISO date: ${iso}`);
  return [Number(match[1]), Number(match[2]), Number(match[3])];
}

const pad = (value: number): string => String(value).padStart(2, '0');
const iso = (year: number, month: number, day: number): string => `${year}-${pad(month)}-${pad(day)}`;

/** The last day of [month] (1 to 12) of [year]. */
function lastDay(year: number, month: number): number {
  return new Date(Date.UTC(year, month, 0)).getUTCDate();
}

/** The first day of the cycle of a yearly benefit (`month` 12 for the aguinaldo, 7 for Bono 14) that holds [date]: the last 1st of that month on or before it. */
export function yearlyCycleStart(month: 12 | 7, date: string): string {
  const [year, m] = parts(date);
  return iso(m >= month ? year : year - 1, month, 1);
}

/** The cycle an application dated [date] draws on (BR-PRL-048): the aguinaldo's starts on the last 1 December, Bono 14's on the last 1 July, severance's on the hire date. */
export function applicationCycleStart(benefit: CashBenefit, date: string, hireDate: string): string {
  switch (benefit) {
    case 'AGUINALDO':
      return yearlyCycleStart(12, date);
    case 'BONO14':
      return yearlyCycleStart(7, date);
    default:
      return hireDate;
  }
}

/**
 * The cycle starts an opening may be recorded for, newest first (UC-PRL-061): each 1 December (aguinaldo) or 1 July (Bono 14) from the
 * hire date to [today], the hire anniversaries (vacation: the application reads the anniversary) and the hire date itself (severance).
 */
export function openingCycleStarts(benefit: Benefit, hireDate: string, today: string): string[] {
  if (benefit === 'INDEMNIZACION') return [hireDate];
  const [hireYear, hireMonth, hireDay] = parts(hireDate);
  const [thisYear] = parts(today);
  const starts: string[] = [];
  for (let year = hireYear; year <= thisYear; year++) {
    let start: string;
    if (benefit === 'VACACION') {
      start = iso(year, hireMonth, Math.min(hireDay, lastDay(year, hireMonth)));
    } else {
      start = iso(year, benefit === 'AGUINALDO' ? 12 : 7, 1);
    }
    if (start >= hireDate && start <= today) starts.push(start);
  }
  return starts.reverse();
}

/** "01/12/2026 - 30/11/2027", or [open] after the start for a cycle that never closes (severance). */
export function cycleLabel(cycleStart: string, cycleEnd: string | null, open: string): string {
  return cycleEnd ? `${formatDate(cycleStart)} - ${formatDate(cycleEnd)}` : `${formatDate(cycleStart)} ${open}`.trim();
}

/** The account of a benefit and cycle, when the answer lists it. */
export function accountOf(accounts: readonly BenefitAccount[], benefit: Benefit, cycleStart: string): BenefitAccount | undefined {
  return accounts.find((account) => account.benefit === benefit && account.cycleStart === cycleStart);
}

/** What an application may ask for: the cycle's available balance, never below 0 (UC-PRL-067). */
export function availableFor(accounts: readonly BenefitAccount[], benefit: Benefit, cycleStart: string): number {
  return Math.max(0, accountOf(accounts, benefit, cycleStart)?.available ?? 0);
}

/** Whether [amount] (cents) is a request the form lets go to the API: above 0 and within [available]. The API checks it again, three times. */
export function amountFits(amount: number | null, available: number): boolean {
  return amount !== null && Number.isInteger(amount) && amount > 0 && amount <= available;
}

/** The voucher a payment needs (UC-PRL-071): 3 to 40 characters for a transfer, 1 to 20 digits for a cheque. */
export function referenceValid(method: PayMethod | string | null, reference: string): boolean {
  const text = reference.trim();
  if (method === 'CHEQUE') return BENEFIT_LIMITS.chequeNumber.test(text);
  if (method === 'TRANSFERENCIA')
    return text.length >= BENEFIT_LIMITS.transferReference.min && text.length <= BENEFIT_LIMITS.transferReference.max;
  return false;
}

/** The person's permissions (the session store has this shape). */
export interface Held {
  can(code: string): boolean;
}

/** Why a button the person's permission opens is nevertheless disabled; the API decides, the screen explains. */
export type Blocked = 'own' | 'paperOfYours' | 'payer' | 'netted' | null;

export interface RowAction {
  readonly action: 'approve' | 'reject' | 'pay' | 'void';
  readonly blocked: Blocked;
}

/** The decisions on an opening the person may take: the recorder is shown them disabled (BR-PRL-048). */
export function openingActions(opening: BenefitOpening, userId: string | null | undefined, held: Held): RowAction[] {
  if (opening.status !== 'PENDIENTE' || !held.can('payroll_change.approve')) return [];
  const blocked: Blocked = ownPaper(userId, opening.recordedBy) ? 'own' : null;
  return [
    { action: 'approve', blocked },
    { action: 'reject', blocked }
  ];
}

/**
 * The steps on an application the person's permissions open (UC-PRL-069..072): who requested it cannot approve or reject it
 * (BR-PRL-050), the payer is neither the requester nor the approver, and the voider is not the payer; a paid application a 20h run
 * netted is not voided. A step a permission does not open is left out; one a rule bars stays, disabled, with its reason.
 */
export function applicationActions(application: BenefitApplication, userId: string | null | undefined, held: Held): RowAction[] {
  switch (application.status) {
    case 'PENDIENTE': {
      if (!held.can('payroll_change.approve')) return [];
      const blocked: Blocked = ownPaper(userId, application.proposedBy) ? 'own' : null;
      return [
        { action: 'approve', blocked },
        { action: 'reject', blocked }
      ];
    }
    case 'AUTORIZADA': {
      if (!held.can('payroll.pay')) return [];
      const blocked: Blocked = ownPaper(userId, application.proposedBy) || ownPaper(userId, application.approvedBy) ? 'paperOfYours' : null;
      return [{ action: 'pay', blocked }];
    }
    case 'PAGADA': {
      if (!held.can('payroll.void')) return [];
      const blocked: Blocked = application.nettedRunId ? 'netted' : ownPaper(userId, application.paidBy) ? 'payer' : null;
      return [{ action: 'void', blocked }];
    }
    default:
      return [];
  }
}

/** The applications of a file in the order the tab lists them: the ones waiting for a step first, then the closed ones, newest first inside each. */
export function applicationsByUrgency(applications: readonly BenefitApplication[]): BenefitApplication[] {
  const rank: Record<ApplicationStatus, number> = { PENDIENTE: 0, AUTORIZADA: 1, PAGADA: 2, RECHAZADA: 3, ANULADA: 3 };
  return [...applications].sort((a, b) => rank[a.status] - rank[b.status] || b.createdAt.localeCompare(a.createdAt));
}

/** Whether a benefit's cycles are listed in days as well as in money (vacation, BR-PRL-049). */
export function hasDays(benefit: Benefit): boolean {
  return benefit === 'VACACION';
}

/** A refusal's params as its text reads them: the cents `PRL_BENEFIT_BALANCE_EXCEEDED` names (`available`, `requested`) as money. */
export function benefitErrorParams(error: Pick<ApiError, 'params'>): Record<string, unknown> {
  const params: Record<string, unknown> = { ...error.params };
  for (const key of ['available', 'requested']) {
    const value = params[key];
    if (typeof value === 'number') params[key] = formatMoney(value);
  }
  return params;
}
