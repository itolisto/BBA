import { describe, expect, it } from 'vitest';
import {
  CARD_TONE,
  REPORT_TONE,
  canOperate,
  cardState,
  hasCards,
  hasReport,
  needsReport,
  pendingCards,
  reportBlockedByCards,
  reportState,
  submitBlock,
  submitBody
} from './operator-rules';

describe('operator-rules', () => {
  it('cards belong to the ordinary run of a closing period and the report to an ordinary run or an advance', () => {
    expect(hasCards({ kind: 'ORDINARIA', periodKind: 'MES' })).toBe(true);
    expect(hasCards({ kind: 'ORDINARIA', periodKind: 'Q2' })).toBe(true);
    expect(hasCards({ kind: 'ORDINARIA', periodKind: 'Q1' })).toBe(false);
    expect(hasCards({ kind: 'ANTICIPO', periodKind: 'Q1' })).toBe(false);
    expect(hasCards({ kind: 'COMPLEMENTARIA', periodKind: 'MES' })).toBe(false);
    for (const kind of ['ORDINARIA', 'ANTICIPO'] as const) expect(hasReport({ kind })).toBe(true);
    for (const kind of ['COMPLEMENTARIA', 'AGUINALDO', 'BONO14'] as const) expect(hasReport({ kind })).toBe(false);
  });

  it('a card is missing, current, stale, or frozen once the run has left its draft (null is not stale)', () => {
    expect(cardState(null)).toBe('MISSING');
    expect(cardState(undefined)).toBe('MISSING');
    expect(cardState({ current: true })).toBe('CURRENT');
    expect(cardState({ current: false })).toBe('STALE');
    expect(cardState({ current: null })).toBe('FROZEN');
    expect(CARD_TONE).toEqual({ MISSING: 'neutral', CURRENT: 'success', STALE: 'warning', FROZEN: 'info' });
  });

  it('keeps the employees whose card is missing or stale, never a frozen one', () => {
    const employees = [
      { code: 'A', card: null },
      { code: 'B', card: { current: true } },
      { code: 'C', card: { current: false } },
      { code: 'D', card: { current: null } }
    ];
    expect(pendingCards(employees).map((employee) => employee.code)).toEqual(['A', 'C']);
  });

  it('a report is current, stale or frozen, and a draft needs a new one when it has none or it is stale', () => {
    expect(reportState({ current: true })).toBe('CURRENT');
    expect(reportState({ current: false })).toBe('STALE');
    expect(reportState({ current: null })).toBe('FROZEN');
    expect(REPORT_TONE.STALE).toBe('warning');
    expect(needsReport(null)).toBe(true);
    expect(needsReport({ current: false })).toBe(true);
    expect(needsReport({ current: true })).toBe(false);
  });

  it('the report waits for the cards of a run that has them, and only for those', () => {
    const missing = [{ card: null }];
    const saved = [{ card: { current: true } }];
    expect(reportBlockedByCards({ kind: 'ORDINARIA', periodKind: 'MES', employees: missing as never })).toBe(true);
    expect(reportBlockedByCards({ kind: 'ORDINARIA', periodKind: 'MES', employees: saved as never })).toBe(false);
    expect(reportBlockedByCards({ kind: 'ANTICIPO', periodKind: 'Q1', employees: missing as never })).toBe(false);
  });

  it('only a preparer works on a draft', () => {
    expect(canOperate({ status: 'BORRADOR' }, true)).toBe(true);
    expect(canOperate({ status: 'BORRADOR' }, false)).toBe(false);
    expect(canOperate({ status: 'EN_REVISION' }, true)).toBe(false);
  });

  describe('the check before "Enviar"', () => {
    const report = (over: object = {}) => ({ id: 'r1', current: true, checkedAt: null, generatedBy: 'u1', ...over });
    const run = (over: object = {}) =>
      ({
        kind: 'ORDINARIA',
        periodKind: 'MES',
        employees: [{ card: { current: true } }],
        operatorReport: report(),
        ...over
      }) as never;

    it('is open for the current report of the one who sends the run', () => {
      expect(submitBlock(run(), 'u1')).toBeNull();
    });

    it('names what is missing, in the order the API refuses it', () => {
      expect(submitBlock(run({ employees: [{ card: null }], operatorReport: null }), 'u1')).toBe('CARDS');
      expect(submitBlock(run({ operatorReport: null }), 'u1')).toBe('NO_REPORT');
      expect(submitBlock(run({ operatorReport: report({ current: false }) }), 'u1')).toBe('STALE');
      expect(submitBlock(run({ operatorReport: report({ checkedAt: '2026-12-20T10:00:00Z' }) }), 'u1')).toBe('ALREADY_CHECKED');
      expect(submitBlock(run(), 'u2')).toBe('OTHER_AUTHOR');
    });

    it('a run with no cards (an advance, a first fortnight) needs the report only', () => {
      const advance = run({ kind: 'ANTICIPO', periodKind: 'Q1', employees: [{ card: null }] });
      expect(submitBlock(advance, 'u1')).toBeNull();
      const first = run({ periodKind: 'Q1', employees: [{ card: null }] });
      expect(submitBlock(first, 'u1')).toBeNull();
    });

    it('sends the named report with the check for an ordinary run and an advance, and no body for another kind', () => {
      expect(submitBody(run())).toEqual({ operatorReportId: 'r1', checked: true });
      expect(submitBody(run({ kind: 'ANTICIPO' }))).toEqual({ operatorReportId: 'r1', checked: true });
      expect(submitBody(run({ kind: 'AGUINALDO' }))).toBeUndefined();
      expect(submitBody(run({ operatorReport: null }))).toBeUndefined();
    });
  });
});
