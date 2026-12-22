import type { StepperStep } from '@bba/ui';

/** UC-INV-009 and BR-INV-043: a transfer has 1 to 100 lines. */
export const MAX_LINES = 100;

/** How many lines a confirmation names before "y N más". */
const NAMED_LINES = 5;

export interface LineDraft {
  readonly productId: string | null;
  readonly quantity: number | null;
}

export interface TransferDraft {
  readonly originBranchId: string | null;
  readonly destinationBranchId: string | null;
}

/** The body of UC-INV-009: the branches and the lines in the order of the form. */
export function transferBody(draft: TransferDraft, lines: readonly LineDraft[]) {
  return {
    originBranchId: draft.originBranchId!,
    destinationBranchId: draft.destinationBranchId!,
    lines: lines.map((line) => ({ productId: line.productId!, quantity: line.quantity! }))
  };
}

/** The first product chosen again on a later line, so the form says it before the API does (BR-INV-043: a product once). */
export function repeatedProducts(productIds: readonly (string | null)[]): ReadonlySet<number> {
  const seen = new Set<string>();
  const repeated = new Set<number>();
  productIds.forEach((id, index) => {
    if (!id) return;
    if (seen.has(id)) repeated.add(index);
    seen.add(id);
  });
  return repeated;
}

export interface NamedLine {
  readonly text: string;
}

/** The lines in words for a confirmation: the first few, then how many more (the whole list is on the page). */
export function linesSummary(lines: readonly NamedLine[], more: (count: number) => string): string {
  const named = lines.slice(0, NAMED_LINES).map((line) => line.text);
  if (lines.length > NAMED_LINES) named.push(more(lines.length - NAMED_LINES));
  return named.join('; ');
}

export interface RoundTexts {
  readonly requested: string;
  readonly approval: string;
  readonly by: (name: string | null | undefined, at: string | null | undefined) => string;
  readonly waiting: string;
}

interface RoundView {
  readonly status: string;
  readonly steps?: readonly { kind: string; actor: { name?: string | null }; at: string; reason?: string | null }[] | null;
}

interface TransferView {
  readonly round: RoundView;
  readonly requestedBy: { name?: string | null };
  readonly createdAt: string;
  readonly decidedBy?: { name?: string | null } | null;
  readonly decidedAt?: string | null;
  readonly rejectionReason?: string | null;
}

/** The transfer's round as `bba-stepper` shows it (ADR-0017 amendment 8: one step after the submission), as an adjustment's. */
export function transferTimeline(transfer: TransferView, texts: RoundTexts): StepperStep[] {
  const steps = transfer.round.steps ?? [];
  const submit = steps.find((step) => step.kind === 'SUBMIT');
  const decision = steps.find((step) => step.kind === 'APPROVE' || step.kind === 'REJECT');
  const requested: StepperStep = {
    label: texts.requested,
    state: 'done',
    detail: texts.by(submit?.actor.name ?? transfer.requestedBy.name, submit?.at ?? transfer.createdAt)
  };
  const decided = texts.by(decision?.actor.name ?? transfer.decidedBy?.name, decision?.at ?? transfer.decidedAt);
  let approval: StepperStep;
  if (transfer.round.status === 'APPROVED') approval = { label: texts.approval, state: 'done', detail: decided };
  else if (transfer.round.status === 'REJECTED')
    approval = { label: texts.approval, state: 'rejected', detail: decided, note: decision?.reason ?? transfer.rejectionReason ?? null };
  else approval = { label: texts.approval, state: 'current', detail: texts.waiting };
  return [requested, approval];
}
