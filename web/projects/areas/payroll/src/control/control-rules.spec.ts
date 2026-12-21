import { describe, expect, it } from 'vitest';
import {
  answerOf,
  canDeclare,
  choiceOfDeclaration,
  confirmBlocker,
  controlFailure,
  draftCount,
  frequenciesOf,
  frequencyShown,
  isStale,
  knownKinds,
  movementsOfKind,
  payEndShown,
  readinessOf,
  standingTone
} from './control-rules';

const gate = (reason: string | null, kinds: string[] = []) => ({ reason, kinds }) as never;

describe('the frequencies a period is controlled for', () => {
  it('lists the ones UC-PRL-109 accepts per period kind, the default first', () => {
    expect(frequenciesOf('Q1')).toEqual(['QUINCENAL', 'MENSUAL_ANTICIPO']);
    expect(frequenciesOf('Q2')).toEqual(['QUINCENAL']);
    expect(frequenciesOf('MES')).toEqual(['MENSUAL', 'MENSUAL_ANTICIPO']);
    expect(frequenciesOf('X')).toEqual([]);
    expect(frequenciesOf(null)).toEqual([]);
  });

  it('shows the asked frequency when the period runs it, else the first, else none', () => {
    expect(frequencyShown('MES', 'MENSUAL_ANTICIPO')).toBe('MENSUAL_ANTICIPO');
    expect(frequencyShown('MES', 'QUINCENAL')).toBe('MENSUAL');
    expect(frequencyShown('Q2', undefined)).toBe('QUINCENAL');
    expect(frequencyShown(null, 'QUINCENAL')).toBeNull();
  });
});

describe('a declaration and its choice', () => {
  it('preselects only a current answer: a stale one is declared again on purpose', () => {
    expect(choiceOfDeclaration({ standing: 'CURRENT', answer: true })).toBe('yes');
    expect(choiceOfDeclaration({ standing: 'CURRENT', answer: false })).toBe('no');
    expect(choiceOfDeclaration({ standing: 'STALE', answer: true })).toBeNull();
    expect(choiceOfDeclaration({ standing: 'NONE', answer: null })).toBeNull();
  });

  it('offers "Declarar" with a choice that is not the current answer', () => {
    expect(canDeclare({ standing: 'NONE', answer: null }, null)).toBe(false);
    expect(canDeclare({ standing: 'NONE', answer: null }, 'no')).toBe(true);
    expect(canDeclare({ standing: 'CURRENT', answer: false }, 'no')).toBe(false);
    expect(canDeclare({ standing: 'CURRENT', answer: false }, 'yes')).toBe(true);
    // The same answer on a stale declaration is a new declaration.
    expect(canDeclare({ standing: 'STALE', answer: true }, 'yes')).toBe(true);
  });

  it('maps a choice to the answer the API takes', () => {
    expect(answerOf('yes')).toBe(true);
    expect(answerOf('no')).toBe(false);
    expect(answerOf(null)).toBeNull();
  });

  it('tones the standings and shows an unknown one neutral', () => {
    expect(standingTone('CURRENT')).toBe('success');
    expect(standingTone('STALE')).toBe('warning');
    expect(standingTone('NONE')).toBe('neutral');
    expect(standingTone('?')).toBe('neutral');
  });
});

describe('what the control holds', () => {
  it('counts the movements of a kind and the drafts of all', () => {
    const movements = [{ kind: 'ALTA' }, { kind: 'BAJA' }, { kind: 'BAJA' }] as never;
    expect(movementsOfKind({ movements }, 'BAJA')).toHaveLength(2);
    expect(movementsOfKind({ movements }, 'SUSPENSION')).toHaveLength(0);
    expect(draftCount({ declarations: [{ drafts: 1 }, { drafts: 0 }, { drafts: 2 }] as never })).toBe(3);
  });

  it('keeps the kinds the page knows, in the order of its rows', () => {
    expect(knownKinds(['SUSPENSION', 'X', 'ALTA'])).toEqual(['ALTA', 'SUSPENSION']);
    expect(knownKinds('BAJA')).toEqual(['BAJA']);
    expect(knownKinds(undefined)).toEqual([]);
  });
});

describe('the confirmation and its blocker', () => {
  it('is offered when the control is ready and not yet confirmed on this roster', () => {
    expect(confirmBlocker({ ready: true, confirmation: null, gate: gate('NOT_CONFIRMED') })).toBeNull();
    expect(confirmBlocker({ ready: true, confirmation: { current: false } as never, gate: gate('ROSTER_CHANGED') })).toBeNull();
  });

  it('names the gate reason and its kinds when the control is not ready', () => {
    expect(confirmBlocker({ ready: false, confirmation: null, gate: gate('DECLARATION_MISSING', ['ALTA']) })).toEqual({
      key: 'payroll.control.blocker.DECLARATION_MISSING',
      kinds: ['ALTA']
    });
    expect(confirmBlocker({ ready: false, confirmation: null, gate: gate(null) })?.key).toBe('payroll.control.blocker.UNKNOWN');
  });

  it('has nothing to confirm when it is already confirmed and current', () => {
    expect(confirmBlocker({ ready: true, confirmation: { current: true } as never, gate: gate(null) })?.key).toBe(
      'payroll.control.blocker.CONFIRMED'
    );
  });

  it('reads the state of the control', () => {
    expect(readinessOf({ ready: false, confirmation: null })).toBe('OPEN');
    expect(readinessOf({ ready: true, confirmation: null })).toBe('READY');
    expect(readinessOf({ ready: true, confirmation: { current: true } as never })).toBe('CONFIRMED');
    expect(readinessOf({ ready: true, confirmation: { current: false } as never })).toBe('CHANGED');
    expect(readinessOf({ ready: false, confirmation: { current: false } as never })).toBe('CHANGED');
  });
});

describe('the refusals of this screen', () => {
  it('translates a declaration the movements contradict by its reason', () => {
    expect(controlFailure('PRL_DECLARATION_INVALID', { reason: 'MOVEMENTS_EXIST', kind: 'BAJA' })).toEqual({
      key: 'payroll.control.errors.declarationInvalid.MOVEMENTS_EXIST',
      params: { reason: 'MOVEMENTS_EXIST', kind: 'BAJA' }
    });
    expect(controlFailure('PRL_DECLARATION_INVALID').key).toBe('core.errors.PRL_DECLARATION_INVALID');
  });

  it('names the reason a confirmation is refused', () => {
    expect(controlFailure('PRL_PERSONNEL_NOT_CONFIRMED', { reason: 'HR_PENDING', kinds: ['BAJA'] }).key).toBe(
      'payroll.control.blocker.HR_PENDING'
    );
  });

  it('says the control changed, and knows it is the one refusal that means a stale page', () => {
    expect(controlFailure('PRL_CONTROL_CHANGED', { kind: 'ALTA' }).key).toBe('payroll.control.changed');
    expect(isStale('PRL_CONTROL_CHANGED')).toBe(true);
    expect(isStale('PRL_DECLARATION_INVALID')).toBe(false);
  });

  it('reuses the movements screen text for a run past its draft, and the core text for any other code', () => {
    expect(controlFailure('PRL_MOVEMENT_PERIOD_CLOSED', { reason: 'RUN_PAST_DRAFT' }).key).toBe(
      'payroll.movements.errors.periodClosed.RUN_PAST_DRAFT'
    );
    expect(controlFailure('AUTH_FORBIDDEN').key).toBe('core.errors.AUTH_FORBIDDEN');
  });
});

describe('"Pagado hasta" on a roster row', () => {
  it('shows when the last paid day is known and is not the Baja', () => {
    expect(payEndShown({ payEndDate: '2026-12-20', projectedTerminationDate: null })).toBe(true);
    expect(payEndShown({ payEndDate: '2026-12-20' })).toBe(true);
    expect(payEndShown({ payEndDate: '2026-12-20', projectedTerminationDate: '2026-12-28' })).toBe(true);
  });

  it('hides when the whole period is paid or the pay ends on the Baja shown', () => {
    expect(payEndShown({ payEndDate: null, projectedTerminationDate: '2026-12-28' })).toBe(false);
    expect(payEndShown({})).toBe(false);
    expect(payEndShown({ payEndDate: '2026-12-28', projectedTerminationDate: '2026-12-28' })).toBe(false);
  });
});
