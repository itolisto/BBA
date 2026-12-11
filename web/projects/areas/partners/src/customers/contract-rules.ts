import type { ContractLineRequest, ContractLineView, CustomerContractRequest, CustomerContractView } from '@bba/api';

/** UC-CLI-015 (BR-CLI-016): the limits of a contract's texts and of the set. */
export const CONTRACT_REFERENCE_MAX = 40;
export const CONTRACT_UNIT_MAX = 60;
export const CONTRACTS_MAX = 100;

/** Slice 20b (BR-BIL-005): a contract's billing frequency, or none when it is not batch-billed. */
export const FREQUENCIES = ['QUINCENAL', 'MENSUAL'] as const;

/** A contract as the dialog edits it: texts trimmed, the dates `YYYY-MM-DD` or empty. */
export interface ContractDraft {
  readonly reference: string;
  readonly businessLineId: string | null;
  readonly unit: string;
  readonly validFrom: string;
  readonly validTo: string;
  readonly frequency: string | null;
  readonly branchId: string | null;
  readonly projectId: string | null;
}

export function draftOf(contract: CustomerContractView): ContractDraft {
  return {
    reference: contract.reference,
    businessLineId: contract.businessLine?.id ?? null,
    unit: contract.unit,
    validFrom: contract.validFrom ?? '',
    validTo: contract.validTo ?? '',
    frequency: contract.frequency ?? null,
    branchId: contract.branch?.id ?? null,
    projectId: contract.project?.id ?? null
  };
}

/** The body's contract of a draft. */
export function requestOf(draft: ContractDraft): CustomerContractRequest {
  return {
    reference: draft.reference.trim(),
    businessLineId: draft.businessLineId,
    unit: draft.unit.trim(),
    validFrom: draft.validFrom || null,
    validTo: draft.validTo || null,
    frequency: (draft.frequency || null) as CustomerContractRequest['frequency'],
    branchId: draft.branchId,
    projectId: draft.projectId
  };
}

export type ContractIssue =
  'referenceRequired' | 'referenceRepeated' | 'unitRequired' | 'datesOrder' | 'branchRequired' | 'projectRequired';

/**
 * What the browser can tell before sending (the server checks it again, UC-CLI-015 E2, E6): a reference and a unit, references
 * unique ignoring case, the end not before the start, a branch with a frequency, and a project on a contract with posts
 * ([withPosts], the references, lower case, of the contracts that have a `PUESTO` line). One list of issues per draft, in order.
 */
export function contractIssues(drafts: readonly ContractDraft[], withPosts: ReadonlySet<string> = new Set()): ContractIssue[][] {
  const seen = new Set<string>();
  return drafts.map((draft) => {
    const issues: ContractIssue[] = [];
    const reference = draft.reference.trim();
    if (reference === '') issues.push('referenceRequired');
    else if (seen.has(reference.toLowerCase())) issues.push('referenceRepeated');
    else seen.add(reference.toLowerCase());
    if (draft.unit.trim() === '') issues.push('unitRequired');
    if (draft.validFrom && draft.validTo && draft.validTo < draft.validFrom) issues.push('datesOrder');
    if (draft.frequency && !draft.branchId) issues.push('branchRequired');
    if (!draft.projectId && withPosts.has(reference.toLowerCase())) issues.push('projectRequired');
    return issues;
  });
}

// ---- UC-CLI-023: a contract's posts and rentals --------------------------------------------------------------------------------

export const LINE_KINDS = ['PUESTO', 'RENTA'] as const;
export const LINES_MAX = 100;
export const LINE_DESCRIPTION_MAX = 200;
export const LINE_SCHEDULE_MAX = 60;

/** A line as the dialog edits it: hours and quantity as the person types them (`8`, `7.5`), dates `YYYY-MM-DD` or empty. */
export interface LineDraft {
  readonly id: string | null;
  readonly kind: string;
  readonly productId: string | null;
  readonly description: string;
  readonly schedule: string;
  readonly shiftHours: string;
  readonly monthlyHours: string;
  readonly quantity: string;
  readonly validFrom: string;
  readonly validTo: string;
}

/** Thousandths of a decimal text (`7.5` → 7500), no floating point; null when empty or not a number with up to three decimals. */
export function parseThousandths(text: string): number | null {
  const trimmed = text.trim().replace(',', '.');
  const match = /^(\d{1,9})(?:\.(\d{1,3}))?$/.exec(trimmed);
  if (!match) return null;
  return Number(match[1]) * 1000 + Number((match[2] ?? '').padEnd(3, '0'));
}

/** The decimal text of thousandths (7500 → `7.5`). */
export function thousandthsText(value: number | null | undefined): string {
  if (value === null || value === undefined) return '';
  const whole = Math.trunc(value / 1000);
  const rest = String(value % 1000)
    .padStart(3, '0')
    .replace(/0+$/, '');
  return rest ? `${whole}.${rest}` : String(whole);
}

export function lineDraftOf(line: ContractLineView): LineDraft {
  return {
    id: line.id,
    kind: line.kind,
    productId: line.product.id,
    description: line.description ?? '',
    schedule: line.schedule ?? '',
    shiftHours: thousandthsText(line.shiftHours),
    monthlyHours: thousandthsText(line.monthlyHours),
    quantity: thousandthsText(line.quantity),
    validFrom: line.validFrom ?? '',
    validTo: line.validTo ?? ''
  };
}

/** The body's line of a draft: a post's fields for a `PUESTO`, the quantity for a `RENTA`, the others null. */
export function lineRequestOf(draft: LineDraft): ContractLineRequest {
  const post = draft.kind === 'PUESTO';
  return {
    id: draft.id,
    kind: draft.kind as ContractLineRequest['kind'],
    productId: draft.productId ?? '',
    description: draft.description.trim() || null,
    schedule: post ? draft.schedule.trim() || null : null,
    shiftHours: post ? parseThousandths(draft.shiftHours) : null,
    monthlyHours: post ? parseThousandths(draft.monthlyHours) : null,
    quantity: post ? null : parseThousandths(draft.quantity),
    validFrom: draft.validFrom || null,
    validTo: draft.validTo || null
  };
}

export type LineIssue = 'productRequired' | 'scheduleRequired' | 'shiftHours' | 'monthlyHours' | 'quantity' | 'datesOrder';

/** What the browser can tell before sending (UC-CLI-023 E2, E4): an item, a post's schedule and hours, a rental's quantity, the dates. */
export function lineIssues(drafts: readonly LineDraft[]): LineIssue[][] {
  return drafts.map((draft) => {
    const issues: LineIssue[] = [];
    if (!draft.productId) issues.push('productRequired');
    if (draft.kind === 'PUESTO') {
      if (draft.schedule.trim() === '') issues.push('scheduleRequired');
      const shift = parseThousandths(draft.shiftHours);
      if (shift === null || shift < 1 || shift > 24_000) issues.push('shiftHours');
      const monthly = parseThousandths(draft.monthlyHours);
      if (monthly === null || monthly < 1 || monthly > 744_000) issues.push('monthlyHours');
    } else {
      const quantity = parseThousandths(draft.quantity);
      if (quantity === null || quantity < 1) issues.push('quantity');
    }
    if (draft.validFrom && draft.validTo && draft.validTo < draft.validFrom) issues.push('datesOrder');
    return issues;
  });
}
