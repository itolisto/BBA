import type { RoundView } from '@bba/api';
import type { StepState } from '@bba/ui';

export type StepKind = RoundView['steps'][number]['kind'];

/** One line of a round's `bba-stepper`: a step that happened, or the stage an open round waits for. */
export interface TimelineItem {
  /** A step's kind, or the stage still ahead (`VALIDATE`, `APPROVE`) of an open round. */
  readonly kind: StepKind;
  readonly state: StepState;
  readonly actor: string | null;
  readonly occurredAt: string | null;
  readonly reason: string | null;
}

/**
 * A round as its stepper shows it, the same for a supplier and a customer (UX audit PARTNERS-07): its steps in the order they
 * happened (a rejection `rejected`, the others `done`), and for an open round the stages it still waits for: review (`current`)
 * and approval (`pending`), or approval (`current`) once validated. A closed round shows only what happened, so an approved one
 * shows its three steps.
 */
export function timelineOf(round: RoundView): TimelineItem[] {
  const happened: TimelineItem[] = round.steps.map((step) => ({
    kind: step.kind,
    state: step.kind === 'REJECT' ? 'rejected' : 'done',
    actor: step.actor.name ?? null,
    occurredAt: step.occurredAt,
    reason: step.reason ?? null
  }));
  if (round.status !== 'OPEN') return happened;
  const waiting = (kind: StepKind, state: StepState): TimelineItem => ({ kind, state, actor: null, occurredAt: null, reason: null });
  return round.steps.some((step) => step.kind === 'VALIDATE')
    ? [...happened, waiting('APPROVE', 'current')]
    : [...happened, waiting('VALIDATE', 'current'), waiting('APPROVE', 'pending')];
}
