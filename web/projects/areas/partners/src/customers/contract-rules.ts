import type { CustomerContractRequest, CustomerContractView } from '@bba/api';

/** UC-CLI-015 (BR-CLI-016): the limits of a contract's texts and of the set. */
export const CONTRACT_REFERENCE_MAX = 40;
export const CONTRACT_UNIT_MAX = 60;
export const CONTRACTS_MAX = 100;

/** A contract as the dialog edits it: texts trimmed, the dates `YYYY-MM-DD` or empty. */
export interface ContractDraft {
  readonly reference: string;
  readonly businessLineId: string | null;
  readonly unit: string;
  readonly validFrom: string;
  readonly validTo: string;
}

export function draftOf(contract: CustomerContractView): ContractDraft {
  return {
    reference: contract.reference,
    businessLineId: contract.businessLine?.id ?? null,
    unit: contract.unit,
    validFrom: contract.validFrom ?? '',
    validTo: contract.validTo ?? ''
  };
}

/** The body's contract of a draft. */
export function requestOf(draft: ContractDraft): CustomerContractRequest {
  return {
    reference: draft.reference.trim(),
    businessLineId: draft.businessLineId,
    unit: draft.unit.trim(),
    validFrom: draft.validFrom || null,
    validTo: draft.validTo || null
  };
}

export type ContractIssue = 'referenceRequired' | 'referenceRepeated' | 'unitRequired' | 'datesOrder';

/**
 * What the browser can tell before sending (the server checks it again, UC-CLI-015 E2): a reference and a unit, references unique
 * ignoring case, the end not before the start. One list of issues per draft, in order.
 */
export function contractIssues(drafts: readonly ContractDraft[]): ContractIssue[][] {
  const seen = new Set<string>();
  return drafts.map((draft) => {
    const issues: ContractIssue[] = [];
    const reference = draft.reference.trim();
    if (reference === '') issues.push('referenceRequired');
    else if (seen.has(reference.toLowerCase())) issues.push('referenceRepeated');
    else seen.add(reference.toLowerCase());
    if (draft.unit.trim() === '') issues.push('unitRequired');
    if (draft.validFrom && draft.validTo && draft.validTo < draft.validFrom) issues.push('datesOrder');
    return issues;
  });
}
