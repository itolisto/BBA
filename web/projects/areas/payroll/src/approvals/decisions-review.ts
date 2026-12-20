import type { DecisionBoardRow, FileChangeResponse, PayChangeResponse, StaffDocumentResponse } from '@bba/api';
import { formatDate, formatMoney, formatQuantity } from '@bba/ui';
import type { DimensionOptions } from '@bba/widgets';
import { changeValueText } from '../changes/changes-rules';
import { changedNames, fieldValueText } from '../files/file-change-rules';

/**
 * One line of "Datos para revisar" (UC-PRL-124): what the approver reads before deciding, from the `review` object exactly as the
 * request's own list returns it. A line holds either a value, or the value before and after.
 */
export interface ReviewLine {
  /** A stable name, for the test id. */
  readonly id: string;
  readonly label: string;
  readonly value?: string;
  readonly before?: string;
  readonly after?: string;
}

/** Translates a key (the page binds it to the translate service). */
export type Translate = (key: string, params?: Record<string, unknown>) => string;

const money = (cents: number | null | undefined) => (cents === null || cents === undefined ? '—' : formatMoney(cents));

/** The lines to review a board row. The value of a file change shows as the API sent it: its account number is masked by the server. */
export function reviewLines(row: DecisionBoardRow, t: Translate, dimensions: DimensionOptions): ReviewLine[] {
  switch (row.type) {
    case 'PAY_CHANGE':
      return payChangeLines(row.review as PayChangeResponse, t);
    case 'FILE_CHANGE':
      return fileChangeLines(row.review as FileChangeResponse, t, dimensions);
    default:
      return documentLines(row.review as StaffDocumentResponse, t);
  }
}

function payChangeLines(change: PayChangeResponse, t: Translate): ReviewLine[] {
  const lines: ReviewLine[] = [
    {
      id: 'value',
      label: t('payroll.decisions.review.value'),
      before: change.previousAmount === null || change.previousAmount === undefined ? '—' : money(change.previousAmount),
      after: changeValueText(change, (key) => t(`payroll.changes.${key}`))
    },
    { id: 'effectiveFrom', label: t('payroll.changes.columns.validFrom'), value: formatDate(change.effectiveFrom) }
  ];
  if (change.principal !== null && change.principal !== undefined) {
    lines.push({ id: 'principal', label: t('payroll.changes.columns.principal'), value: money(change.principal) });
  }
  if (change.agreement) lines.push({ id: 'agreement', label: t('payroll.changes.columns.agreement'), value: change.agreement });
  if (change.indicator) lines.push({ id: 'indicator', label: t('payroll.changes.columns.indicator'), value: change.indicator });
  lines.push({ id: 'support', label: t('payroll.changes.columns.support'), value: change.support });
  return lines;
}

function fileChangeLines(change: FileChangeResponse, t: Translate, dimensions: DimensionOptions): ReviewLine[] {
  const text = (name: string, raw: unknown) => fieldValueText(name, raw, (key) => t(key), dimensions);
  const lines: ReviewLine[] = changedNames(change.scope, change.after).map((name) => ({
    id: name,
    label: t(`payroll.fileChange.fields.${name}`),
    before: text(name, change.before[name]),
    after: text(name, change.after[name])
  }));
  lines.push({ id: 'support', label: t('payroll.fileChange.support'), value: change.support ?? '—' });
  return lines;
}

function documentLines(document: StaffDocumentResponse, t: Translate): ReviewLine[] {
  const span =
    document.dateTo !== document.dateFrom
      ? `${formatDate(document.dateFrom)} - ${formatDate(document.dateTo)}`
      : formatDate(document.dateFrom);
  const lines: ReviewLine[] = [
    { id: 'span', label: t('payroll.documents.columns.span'), value: span },
    { id: 'days', label: t('payroll.documents.columns.days'), value: formatQuantity(document.days) },
    { id: 'reference', label: t('payroll.documents.columns.reference'), value: document.reference }
  ];
  if (document.salaryAdjustment !== null && document.salaryAdjustment !== undefined) {
    lines.push({ id: 'adjustment', label: t('payroll.decisions.review.adjustment'), value: money(document.salaryAdjustment) });
  }
  return lines;
}

/** The kind as the board's column names it: a pay change's concept, a file change's scope, a document's kind. */
export function kindKey(row: Pick<DecisionBoardRow, 'type' | 'kind'>): string {
  switch (row.type) {
    case 'PAY_CHANGE':
      return `payroll.changes.kind.${row.kind}`;
    case 'FILE_CHANGE':
      return `payroll.fileChange.scope.${row.kind}`;
    default:
      return `payroll.documents.kind.${row.kind}`;
  }
}
