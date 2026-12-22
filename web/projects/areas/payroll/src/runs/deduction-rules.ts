import type {
  AdvanceDecisionRequest,
  PayrollRunResponse,
  RunDeductionRequest,
  RunEmployeeResponse,
  RunIsrEntryRequest,
  RunSalaryAdvanceResponse
} from '@bba/api';
import { showsEntries } from './monthly-entry-rules';

/** UC-PRL-088 and UC-PRL-089's limits: cents, the references' lengths (BR-PRL-058, BR-PRL-060, BR-PRL-061), the reason of a deferral. */
export const DEDUCTION_LIMITS = { cents: 100_000_000, textMin: 3, textMax: 120, isrTextMax: 160, reasonMax: 160 } as const;

export type FeeMode = 'TASA' | 'MONTO' | 'NINGUNA';
export type AdvanceChoice = 'DESCONTAR' | 'DIFERIR';
export type IsrMode = 'AUTOMATICO' | 'OPERADOR';

/** The month's deductions are those of the settlement: the ordinary run of a period that closes a month (the same runs as the entries). */
export function showsDeductions(run: Pick<PayrollRunResponse, 'kind' | 'periodKind'>): boolean {
  return showsEntries(run);
}

/** Written while the run is a draft, by someone who may prepare (the server decides; this only hides the buttons). */
export function canEditDeductions(run: Pick<PayrollRunResponse, 'kind' | 'periodKind' | 'status'>, mayPrepare: boolean): boolean {
  return mayPrepare && showsDeductions(run) && run.status === 'BORRADOR';
}

/** The sum of an employee's lines of one concept (an `ANTICIPO_EXTRAORDINARIO` has one line per advance); 0 with none. */
export function amountOf(employee: Pick<RunEmployeeResponse, 'lines'>, concept: string): number {
  return employee.lines.filter((line) => line.concept === concept).reduce((sum, line) => sum + line.amount, 0);
}

/** What the employee's advances stand at in this run: how many are discounted, deferred, or still wait for a decision. */
export interface AdvanceSummary {
  readonly discounted: number;
  readonly deferred: number;
  readonly undecided: number;
  readonly claimed: number;
}

export function summarize(advances: readonly RunSalaryAdvanceResponse[]): AdvanceSummary {
  let discounted = 0;
  let deferred = 0;
  let undecided = 0;
  let claimed = 0;
  for (const advance of advances) {
    if (advance.decision === 'DESCONTAR') discounted++;
    else if (advance.decision === 'DIFERIR') deferred++;
    else if (advance.claimedByRunNumber) claimed++;
    else undecided++;
  }
  return { discounted, deferred, undecided, claimed };
}

/** What one advance holds in the dialog: a decision (null: none yet) and, for a deferral, its reason. */
export interface AdvanceDraft {
  readonly advanceId: string;
  readonly decision: AdvanceChoice | null;
  readonly reason: string;
}

/** What the "Descuentos" dialog holds. An empty amount is 0 for the judicial one and "the standing instalment" for the loan. */
export interface DeductionDraft {
  readonly judicial: number | null;
  readonly courtOrder: string;
  readonly loan: number | null;
  readonly loanReference: string;
  readonly feeMode: FeeMode | null;
  readonly feeAmount: number | null;
  readonly feeReference: string;
  /** Null: the employee has no advance open, so the body leaves the run's decisions as they are. */
  readonly advances: readonly AdvanceDraft[] | null;
}

export type DeductionProblem =
  'moneyInvalid' | 'courtOrderRequired' | 'referenceRequired' | 'textLength' | 'feeAmountRequired' | 'reasonRequired' | 'reasonLength';

export type DeductionField =
  'judicial' | 'courtOrder' | 'loan' | 'loanReference' | 'feeMode' | 'feeAmount' | 'feeReference' | `reason:${string}`;

const isCents = (value: number): boolean => Number.isInteger(value) && value >= 0 && value <= DEDUCTION_LIMITS.cents;
const lengthOk = (text: string, max: number): boolean => text.length >= DEDUCTION_LIMITS.textMin && text.length <= max;

/** The body of UC-PRL-088 from the draft, or the first problem the form can see before asking the server (which stays the control). */
export function deductionBody(
  draft: DeductionDraft
): { body: Omit<RunDeductionRequest, 'expectedRowVersion'> } | { problem: DeductionProblem; field: DeductionField } {
  const judicial = draft.judicial ?? 0;
  if (!isCents(judicial)) return { problem: 'moneyInvalid', field: 'judicial' };
  const order = draft.courtOrder.trim();
  if (judicial > 0 && order === '') return { problem: 'courtOrderRequired', field: 'courtOrder' };
  if (judicial > 0 && !lengthOk(order, DEDUCTION_LIMITS.textMax)) return { problem: 'textLength', field: 'courtOrder' };

  let loanReference: string | null = null;
  if (draft.loan !== null) {
    if (!isCents(draft.loan)) return { problem: 'moneyInvalid', field: 'loan' };
    loanReference = draft.loanReference.trim();
    if (loanReference === '') return { problem: 'referenceRequired', field: 'loanReference' };
    if (!lengthOk(loanReference, DEDUCTION_LIMITS.textMax)) return { problem: 'textLength', field: 'loanReference' };
  }

  let feeReference: string | null = null;
  let feeAmount: number | null = null;
  if (draft.feeMode !== null) {
    feeReference = draft.feeReference.trim();
    if (feeReference === '') return { problem: 'referenceRequired', field: 'feeReference' };
    if (!lengthOk(feeReference, DEDUCTION_LIMITS.textMax)) return { problem: 'textLength', field: 'feeReference' };
    if (draft.feeMode === 'MONTO') {
      if (draft.feeAmount === null) return { problem: 'feeAmountRequired', field: 'feeAmount' };
      if (!isCents(draft.feeAmount)) return { problem: 'moneyInvalid', field: 'feeAmount' };
      feeAmount = draft.feeAmount;
    }
  }

  let advances: AdvanceDecisionRequest[] | null = null;
  if (draft.advances !== null) {
    advances = [];
    for (const advance of draft.advances) {
      if (advance.decision === null) continue;
      const reason = advance.reason.trim();
      if (advance.decision === 'DIFERIR') {
        if (reason === '') return { problem: 'reasonRequired', field: `reason:${advance.advanceId}` };
        if (!lengthOk(reason, DEDUCTION_LIMITS.reasonMax)) return { problem: 'reasonLength', field: `reason:${advance.advanceId}` };
      }
      advances.push({
        advanceId: advance.advanceId,
        decision: advance.decision,
        reason: advance.decision === 'DIFERIR' ? reason : null
      });
    }
  }

  return {
    body: {
      judicialAmount: judicial,
      courtOrder: judicial > 0 ? order : null,
      loanAmount: draft.loan,
      loanReference,
      feeMode: draft.feeMode,
      feeAmount,
      feeReference,
      advances
    }
  };
}

/** What the "ISR del mes" dialog holds. */
export interface IsrDraft {
  readonly mode: IsrMode;
  readonly amount: number | null;
  readonly reference: string;
}

export type IsrProblem = 'amountRequired' | 'moneyInvalid' | 'referenceRequired' | 'textLength';

/** The body of UC-PRL-089: `OPERADOR` carries the amount (0 allowed) and its reference, `AUTOMATICO` neither. */
export function isrBody(
  draft: IsrDraft
): { body: Omit<RunIsrEntryRequest, 'expectedRowVersion'> } | { problem: IsrProblem; field: 'amount' | 'reference' } {
  if (draft.mode === 'AUTOMATICO') return { body: { mode: 'AUTOMATICO', amount: null, reference: null } };
  if (draft.amount === null) return { problem: 'amountRequired', field: 'amount' };
  if (!isCents(draft.amount)) return { problem: 'moneyInvalid', field: 'amount' };
  const reference = draft.reference.trim();
  if (reference === '') return { problem: 'referenceRequired', field: 'reference' };
  if (!lengthOk(reference, DEDUCTION_LIMITS.isrTextMax)) return { problem: 'textLength', field: 'reference' };
  return { body: { mode: 'OPERADOR', amount: draft.amount, reference } };
}
