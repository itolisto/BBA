import type {
  AttendanceRowItem,
  HeldCaseResponse,
  LabourFileResponse,
  MonthlyEntryRow,
  NoveltyItem,
  PayChangeResponse,
  PayrollSettingsResponse,
  RunDeductionResponse,
  RunIsrEntryResponse,
  RunSalaryAdvanceResponse
} from '@bba/api';
import { formatDate, formatMoney, formatQuantity, parseQuantity } from '@bba/ui';
import { NOVELTY_KINDS, type NoveltyKind, hoursToThousandths, noveltyUnit } from '../attendance/attendance-rules';
import type { Field, Snapshot } from './record-conflict';

/**
 * What each record of the nine dialogs is compared and shown by (GEN-11): one builder for what is stored, one for what the form would
 * save. The second follows the body the dialog sends, so what the table shows is what gets written.
 */

export type Translate = (key: string, params?: Record<string, unknown>) => string;

const EMPTY = '—';

function field(id: string, label: string, value: Field['value'], text?: string): Field {
  return { id, label, value, text: text ?? (value === null || value === '' ? EMPTY : String(value)) };
}

function words(t: Translate, id: string, label: string, value: string | null | undefined): Field {
  return field(id, t(label), value ? value : null);
}

function money(t: Translate, id: string, label: string, cents: number | null | undefined, none?: string): Field {
  return field(id, t(label), cents ?? null, cents === null || cents === undefined ? (none ?? EMPTY) : formatMoney(cents));
}

/** An enum's value, shown by the label `key` names; written as a whole template so `i18n:check` sees its prefix. */
function choice(
  t: Translate,
  id: string,
  label: string,
  value: string | null | undefined,
  key: (value: string) => string,
  none = EMPTY
): Field {
  return field(id, t(label), value ?? null, value ? t(key(value)) : none);
}

function day(t: Translate, id: string, label: string, iso: string | null | undefined): Field {
  return field(id, t(label), iso ?? null, iso ? formatDate(iso) : EMPTY);
}

/** UC-PRL-041: the settings. */
export interface SettingsValues {
  readonly hourDivisor: number | string;
  readonly defaultFrequency: string | null;
  readonly employerIgssNumber: string | null;
}

export function typedSettings(raw: { hourDivisor: string; defaultFrequency: string | null; employerIgssNumber: string }): SettingsValues {
  const divisor = raw.hourDivisor.trim();
  return {
    hourDivisor: /^\d+$/.test(divisor) ? Number(divisor) : divisor,
    defaultFrequency: raw.defaultFrequency,
    employerIgssNumber: raw.employerIgssNumber.trim() || null
  };
}

export function settingsFields(values: SettingsValues | PayrollSettingsResponse, t: Translate): Snapshot {
  return [
    field('hourDivisor', t('payroll.rules.settings.hourDivisor'), values.hourDivisor),
    choice(
      t,
      'defaultFrequency',
      'payroll.rules.settings.defaultFrequency',
      values.defaultFrequency,
      (value) => `payroll.frequency.${value}`
    ),
    words(t, 'employerIgssNumber', 'payroll.rules.settings.employerIgssNumber', values.employerIgssNumber)
  ];
}

/** UC-PRL-013: an attendance row's correctable values. `hours` is the typed text when it is not a number. */
export interface RowValues {
  readonly status: string | null;
  readonly kind: string | null;
  readonly hours: number | string;
  readonly start: string | null;
  readonly end: string | null;
  readonly restDay: boolean;
}

/** `HH:MM`, or null when blank; the typed text when it is not a time (the form refuses it before sending). */
function time(text: string): string | null {
  const trimmed = text.trim();
  if (trimmed === '') return null;
  const match = /^([01]?\d|2[0-3]):([0-5]\d)$/.exec(trimmed);
  return match ? `${match[1].padStart(2, '0')}:${match[2]}` : trimmed;
}

/** An absence carries no hours and is no rest day; a present mark keeps the stored rest day. */
export function typedRow(
  raw: { status: string | null; kind: string | null; hours: string; start: string; end: string },
  stored: Pick<AttendanceRowItem, 'restDay'>
): RowValues {
  const absent = raw.status === 'AUSENCIA';
  return {
    status: raw.status,
    kind: raw.kind,
    hours: absent ? 0 : (hoursToThousandths(raw.hours.trim()) ?? raw.hours.trim()),
    start: time(raw.start),
    end: time(raw.end),
    restDay: absent ? false : stored.restDay
  };
}

/** The merge patch of what differs from the stored row (UC-PRL-013). */
export function correctionPatch(typed: RowValues, stored: AttendanceRowItem, reason: string): Record<string, unknown> {
  const patch: Record<string, unknown> = { reason };
  if (typed.hours !== stored.hours) patch['hours'] = typed.hours;
  if (typed.status !== stored.status) patch['status'] = typed.status;
  if (typed.kind !== stored.kind) patch['kind'] = typed.kind;
  if (typed.start !== (stored.start ?? null)) patch['start'] = typed.start;
  if (typed.end !== (stored.end ?? null)) patch['end'] = typed.end;
  if (stored.restDay && !typed.restDay) patch['restDay'] = false;
  return patch;
}

export function rowFields(values: RowValues | AttendanceRowItem, t: Translate): Snapshot {
  const hours = values.hours;
  return [
    choice(t, 'status', 'payroll.attendance.correctDialog.status', values.status, (value) => `payroll.attendance.rowStatus.${value}`),
    choice(t, 'kind', 'payroll.attendance.kindColumn', values.kind, (value) => `payroll.attendance.rowKind.${value}`),
    field('hours', t('payroll.attendance.hours'), hours, typeof hours === 'number' ? formatQuantity(hours) : hours || EMPTY),
    words(t, 'start', 'payroll.attendance.column.start', values.start),
    words(t, 'end', 'payroll.attendance.column.end', values.end),
    field(
      'restDay',
      t('payroll.attendance.column.restDay'),
      values.restDay,
      t(values.restDay ? 'payroll.conflict.yes' : 'payroll.conflict.no')
    )
  ];
}

/** UC-PRL-095: the month's entry of a file. With no entry, what stands is the file's own values. */
interface EntryValues {
  readonly overtimeHours: number | string;
  readonly extraBonus: number;
  readonly productivity: number;
  readonly agreement?: string | null;
  readonly indicator?: string | null;
  readonly support?: string | null;
}

function entryValueFields(values: EntryValues, t: Translate): Field[] {
  const hours = values.overtimeHours;
  return [
    field('overtimeHours', t('payroll.runs.entries.hours'), hours, typeof hours === 'number' ? formatQuantity(hours) : hours),
    money(t, 'extraBonus', 'payroll.runs.entries.bonus', values.extraBonus),
    money(t, 'productivity', 'payroll.runs.entries.productivity', values.productivity),
    words(t, 'agreement', 'payroll.runs.entries.agreement', values.agreement),
    words(t, 'indicator', 'payroll.runs.entries.indicator', values.indicator),
    words(t, 'support', 'payroll.runs.entries.support', values.support)
  ];
}

export function entryFields(row: MonthlyEntryRow, t: Translate): Snapshot {
  const entry = row.entry ?? null;
  return [
    field('entry', t('payroll.conflict.entry'), entry !== null, t(entry ? 'payroll.conflict.entryStored' : 'payroll.conflict.entryNone')),
    ...entryValueFields(entry ?? { overtimeHours: 0, extraBonus: row.standing.extraBonus, productivity: row.standing.productivity }, t)
  ];
}

export function typedEntryFields(
  raw: { hours: string; bonus: number | null; productivity: number | null; agreement: string; indicator: string; support: string },
  t: Translate
): Snapshot {
  const hours = raw.hours.trim();
  return [
    field('entry', t('payroll.conflict.entry'), true, t('payroll.conflict.entrySaving')),
    ...entryValueFields(
      {
        overtimeHours: hours === '' ? 0 : (parseQuantity(hours) ?? hours),
        extraBonus: raw.bonus ?? 0,
        productivity: raw.productivity ?? 0,
        agreement: raw.agreement.trim(),
        indicator: raw.indicator.trim(),
        support: raw.support.trim()
      },
      t
    )
  ];
}

/** UC-PRL-014: an employee's novedades of the period, a quantity and a reason per kind. */
export interface NoveltyValue {
  readonly kind: NoveltyKind;
  readonly quantity: number | string;
  readonly reason: string | null;
}

/** What the body would hold: a blank or zero quantity removes the novelty; a kind the file does not take is not sent. */
export function typedNovelties(
  kinds: readonly NoveltyKind[],
  raw: Readonly<Record<NoveltyKind, { quantity: string; reason: string }>>
): NoveltyValue[] {
  const values: NoveltyValue[] = [];
  for (const kind of kinds) {
    const text = raw[kind].quantity.trim();
    if (!text) continue;
    const quantity = parseQuantity(text);
    if (quantity === 0) continue;
    values.push({ kind, quantity: quantity ?? text, reason: raw[kind].reason.trim() || null });
  }
  return values;
}

export function noveltyFields(items: readonly (NoveltyValue | NoveltyItem)[], t: Translate): Snapshot {
  return NOVELTY_KINDS.flatMap((kind) => {
    const item = items.find((candidate) => candidate.kind === kind);
    const names = { kind: t(`payroll.attendance.noveltyKind.${kind}`), unit: t(`payroll.attendance.unitLabel.${noveltyUnit(kind)}`) };
    const quantity = item?.quantity ?? null;
    return [
      field(
        `${kind}.quantity`,
        t('payroll.conflict.noveltyQuantity', names),
        quantity,
        typeof quantity === 'number' ? formatQuantity(quantity) : (quantity ?? EMPTY)
      ),
      field(`${kind}.reason`, t('payroll.conflict.noveltyReason', names), item?.reason || null)
    ];
  });
}

/** UC-PRL-088: the employee's deductions row and the decision on each advance. */
export interface DeductionValues {
  readonly judicialAmount: number;
  readonly courtOrder: string | null;
  readonly loanAmount: number | null;
  readonly loanReference: string | null;
  readonly feeMode: string | null;
  readonly feeAmount: number | null;
  readonly feeReference: string | null;
  readonly advances: readonly AdvanceValue[];
}

export interface AdvanceValue {
  readonly advanceId: string;
  readonly number: string;
  readonly decision: string | null;
  readonly reason: string | null;
  readonly claimedByRunNumber?: string | null;
}

export function storedDeductions(saved: RunDeductionResponse | null, advances: readonly RunSalaryAdvanceResponse[]): DeductionValues {
  return {
    judicialAmount: saved?.judicialAmount ?? 0,
    courtOrder: saved?.courtOrder || null,
    loanAmount: saved?.loanAmount ?? null,
    loanReference: saved?.loanReference || null,
    feeMode: saved?.feeMode ?? null,
    feeAmount: saved?.feeAmount ?? null,
    feeReference: saved?.feeReference || null,
    advances: advances.map((advance) => ({
      advanceId: advance.advanceId,
      number: advance.number,
      decision: advance.decision ?? null,
      reason: advance.reason || null,
      claimedByRunNumber: advance.claimedByRunNumber ?? null
    }))
  };
}

/** What the body would hold (`deductionBody`): a reference goes only with its amount, a reason only with a deferral. */
export function typedDeductions(
  raw: {
    judicial: number | null;
    courtOrder: string;
    loan: number | null;
    loanReference: string;
    feeMode: string | null;
    feeAmount: number | null;
    feeReference: string;
    advances: Readonly<Record<string, { decision: string | null; reason: string }>>;
  },
  advances: readonly RunSalaryAdvanceResponse[]
): DeductionValues {
  const judicial = raw.judicial ?? 0;
  return {
    judicialAmount: judicial,
    courtOrder: judicial > 0 ? raw.courtOrder.trim() || null : null,
    loanAmount: raw.loan,
    loanReference: raw.loan === null ? null : raw.loanReference.trim() || null,
    feeMode: raw.feeMode,
    feeAmount: raw.feeMode === 'MONTO' ? raw.feeAmount : null,
    feeReference: raw.feeMode ? raw.feeReference.trim() || null : null,
    advances: advances.map((advance) => {
      const typed = advance.claimedByRunNumber ? undefined : raw.advances[advance.advanceId];
      const decision = typed ? typed.decision : (advance.decision ?? null);
      const reason = typed ? (decision === 'DIFERIR' ? typed.reason.trim() : '') : (advance.reason ?? '');
      return {
        advanceId: advance.advanceId,
        number: advance.number,
        decision,
        reason: reason || null,
        claimedByRunNumber: advance.claimedByRunNumber ?? null
      };
    })
  };
}

export function deductionFields(values: DeductionValues, t: Translate): Snapshot {
  const fields: Field[] = [
    money(t, 'judicialAmount', 'payroll.runs.deductions.judicialAmount', values.judicialAmount),
    words(t, 'courtOrder', 'payroll.runs.deductions.courtOrder', values.courtOrder),
    money(t, 'loanAmount', 'payroll.runs.deductions.loanAmount', values.loanAmount, t('payroll.conflict.standing')),
    words(t, 'loanReference', 'payroll.conflict.loanReference', values.loanReference),
    choice(
      t,
      'feeMode',
      'payroll.runs.deductions.feeMode',
      values.feeMode,
      (value) => `payroll.runs.deductions.feeModes.${value}`,
      t('payroll.runs.deductions.feeModes.STANDING')
    ),
    money(t, 'feeAmount', 'payroll.runs.deductions.feeAmount', values.feeAmount),
    words(t, 'feeReference', 'payroll.conflict.feeReference', values.feeReference)
  ];
  for (const advance of values.advances) {
    const names = { number: advance.number };
    const claimed = !advance.decision && advance.claimedByRunNumber ? advance.claimedByRunNumber : null;
    fields.push(
      field(
        `advance.${advance.advanceId}.decision`,
        t('payroll.conflict.advance', names),
        // A value even when undecided, so an advance that appeared or went counts as a change.
        advance.decision ?? claimed ?? 'NONE',
        claimed
          ? t('payroll.runs.deductions.dialog.claimed', { number: claimed })
          : t(`payroll.runs.deductions.decisions.${advance.decision ?? 'NONE'}`)
      ),
      field(`advance.${advance.advanceId}.reason`, t('payroll.conflict.advanceReason', names), advance.reason)
    );
  }
  return fields;
}

/** UC-PRL-089: the ISR entry the run stores for the employee, null with none. */
export interface IsrValues {
  readonly mode: string;
  readonly amount?: number | null;
  readonly reference?: string | null;
}

export function typedIsr(raw: { mode: string | null; amount: number | null; reference: string }): IsrValues {
  return raw.mode === 'AUTOMATICO'
    ? { mode: 'AUTOMATICO', amount: null, reference: null }
    : { mode: 'OPERADOR', amount: raw.amount, reference: raw.reference.trim() || null };
}

export function isrFields(values: IsrValues | RunIsrEntryResponse | null, t: Translate): Snapshot {
  return [
    choice(t, 'mode', 'payroll.runs.isr.mode', values?.mode, (value) => `payroll.runs.isr.modes.${value}`, t('payroll.conflict.entryNone')),
    money(t, 'amount', 'payroll.runs.isr.amount', values?.amount),
    words(t, 'reference', 'payroll.runs.isr.reference', values?.reference)
  ];
}

/** UC-PRL-053: what a pay change shows its approver. */
export function changeFields(change: PayChangeResponse, t: Translate): Snapshot {
  return [
    choice(t, 'status', 'payroll.conflict.status', change.status, (value) => `payroll.decision.${value}`),
    money(t, 'amount', 'payroll.changes.approve.salary', change.amount),
    day(t, 'effectiveFrom', 'payroll.conflict.effectiveFrom', change.effectiveFrom),
    money(t, 'previousAmount', 'payroll.conflict.previousSalary', change.previousAmount),
    words(t, 'support', 'payroll.conflict.support', change.support),
    field('revision', t('payroll.conflict.revision'), change.revision)
  ];
}

/** UC-PRL-077: what a held case shows the accountant who answers it. */
export function caseFields(held: HeldCaseResponse, t: Translate): Snapshot {
  return [
    choice(t, 'stage', 'payroll.conflict.stage', held.stage, (value) => `payroll.cases.stage.${value}`),
    choice(t, 'runStatus', 'payroll.conflict.runStatus', held.runStatus, (value) => `payroll.runs.status.${value}`),
    words(t, 'note', 'payroll.conflict.holdNote', held.note),
    words(t, 'askNote', 'payroll.conflict.askNote', held.askNote),
    choice(t, 'outcome', 'payroll.cases.answer.outcome', held.outcome, (value) => `payroll.cases.outcome.${value}`),
    words(t, 'answerNote', 'payroll.cases.answer.note', held.answerNote)
  ];
}

/** UC-PRL-008: what a post assignment depends on in a labour file. */
export function fileFields(file: LabourFileResponse, t: Translate): Snapshot {
  const open = file.postAssignments.find((assignment) => !assignment.validTo);
  const post = open
    ? [open.contractReference && `${open.contractReference}-${open.lineNumber}`, open.description, formatDate(open.validFrom)]
        .filter((part) => !!part)
        .join(' · ')
    : null;
  return [
    choice(t, 'status', 'payroll.conflict.status', file.status, (value) => `payroll.status.${value}`),
    words(t, 'post', 'payroll.conflict.currentPost', post),
    choice(t, 'scheme', 'payroll.conflict.scheme', file.scheme, (value) => `payroll.scheme.${value}`),
    day(t, 'hireDate', 'payroll.conflict.hireDate', file.hireDate)
  ];
}
