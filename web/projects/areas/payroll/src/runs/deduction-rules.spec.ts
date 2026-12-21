import { describe, expect, it } from 'vitest';
import { type DeductionDraft, amountOf, canEditDeductions, deductionBody, isrBody, showsDeductions, summarize } from './deduction-rules';

const draft = (over: Partial<DeductionDraft> = {}): DeductionDraft => ({
  judicial: null,
  courtOrder: '',
  loan: null,
  loanReference: '',
  feeMode: null,
  feeAmount: null,
  feeReference: '',
  advances: null,
  ...over
});

describe('showsDeductions and canEditDeductions', () => {
  it('follows the settlement: the ordinary run of a period that closes a month', () => {
    expect(showsDeductions({ kind: 'ORDINARIA', periodKind: 'MES' })).toBe(true);
    expect(showsDeductions({ kind: 'ORDINARIA', periodKind: 'Q2' })).toBe(true);
    expect(showsDeductions({ kind: 'ORDINARIA', periodKind: 'Q1' })).toBe(false);
    expect(showsDeductions({ kind: 'ANTICIPO', periodKind: 'MES' })).toBe(false);
  });

  it('is editable on a draft by someone who may prepare', () => {
    const run = { kind: 'ORDINARIA', periodKind: 'MES', status: 'BORRADOR' } as const;
    expect(canEditDeductions(run, true)).toBe(true);
    expect(canEditDeductions(run, false)).toBe(false);
    expect(canEditDeductions({ ...run, status: 'APROBADA' }, true)).toBe(false);
  });
});

describe('amountOf and summarize', () => {
  it('sums the lines of one concept', () => {
    const lines = [
      { concept: 'ANTICIPO_EXTRAORDINARIO', amount: 10_000 },
      { concept: 'ANTICIPO_EXTRAORDINARIO', amount: 5_000 },
      { concept: 'ISR', amount: 700 }
    ] as never;
    expect(amountOf({ lines }, 'ANTICIPO_EXTRAORDINARIO')).toBe(15_000);
    expect(amountOf({ lines }, 'RETENCION_JUDICIAL')).toBe(0);
  });

  it('counts the advances by what stands in the run', () => {
    const advances = [
      { decision: 'DESCONTAR', claimedByRunNumber: null },
      { decision: 'DIFERIR', claimedByRunNumber: null },
      { decision: null, claimedByRunNumber: null },
      { decision: null, claimedByRunNumber: 'PLN-2026-0009' }
    ] as never;
    expect(summarize(advances)).toEqual({ discounted: 1, deferred: 1, undecided: 1, claimed: 1 });
  });
});

describe('deductionBody', () => {
  it('sends the defaults: nothing judicial, the standing loan and fee, no advance touched', () => {
    expect(deductionBody(draft())).toEqual({
      body: {
        judicialAmount: 0,
        courtOrder: null,
        loanAmount: null,
        loanReference: null,
        feeMode: null,
        feeAmount: null,
        feeReference: null,
        advances: null
      }
    });
  });

  it('asks for the court order with a judicial amount', () => {
    expect(deductionBody(draft({ judicial: 50_000 }))).toEqual({ problem: 'courtOrderRequired', field: 'courtOrder' });
    expect(deductionBody(draft({ judicial: 50_000, courtOrder: 'ab' }))).toEqual({ problem: 'textLength', field: 'courtOrder' });
    const ok = deductionBody(draft({ judicial: 50_000, courtOrder: ' Juzgado 3 ' }));
    expect(ok).toMatchObject({ body: { judicialAmount: 50_000, courtOrder: 'Juzgado 3' } });
  });

  it('drops the court order of a zero amount', () => {
    expect(deductionBody(draft({ judicial: 0, courtOrder: 'Juzgado 3' }))).toMatchObject({ body: { courtOrder: null } });
  });

  it('refuses an amount out of range', () => {
    expect(deductionBody(draft({ judicial: -1 }))).toEqual({ problem: 'moneyInvalid', field: 'judicial' });
    expect(deductionBody(draft({ judicial: 100_000_001, courtOrder: 'Juzgado 3' }))).toEqual({
      problem: 'moneyInvalid',
      field: 'judicial'
    });
  });

  it('asks for the document of a loan override, which may be 0', () => {
    expect(deductionBody(draft({ loan: 0 }))).toEqual({ problem: 'referenceRequired', field: 'loanReference' });
    expect(deductionBody(draft({ loan: 0, loanReference: 'Carta 12' }))).toMatchObject({
      body: { loanAmount: 0, loanReference: 'Carta 12' }
    });
  });

  it('asks for the authorisation of a fee override and the amount of MONTO', () => {
    expect(deductionBody(draft({ feeMode: 'TASA' }))).toEqual({ problem: 'referenceRequired', field: 'feeReference' });
    expect(deductionBody(draft({ feeMode: 'MONTO', feeReference: 'Acta 4' }))).toEqual({
      problem: 'feeAmountRequired',
      field: 'feeAmount'
    });
    expect(deductionBody(draft({ feeMode: 'MONTO', feeAmount: 7_500, feeReference: 'Acta 4' }))).toMatchObject({
      body: { feeMode: 'MONTO', feeAmount: 7_500, feeReference: 'Acta 4' }
    });
    // The amount only goes with MONTO.
    expect(deductionBody(draft({ feeMode: 'TASA', feeAmount: 7_500, feeReference: 'Acta 4' }))).toMatchObject({
      body: { feeMode: 'TASA', feeAmount: null }
    });
  });

  it('sends the decisions made and asks for the reason of a deferral', () => {
    const advances = [
      { advanceId: 'a', decision: 'DESCONTAR', reason: 'ignored' },
      { advanceId: 'b', decision: null, reason: '' }
    ] as const;
    expect(deductionBody(draft({ advances }))).toMatchObject({
      body: { advances: [{ advanceId: 'a', decision: 'DESCONTAR', reason: null }] }
    });
    const deferred = [{ advanceId: 'a', decision: 'DIFERIR', reason: '' }] as const;
    expect(deductionBody(draft({ advances: deferred }))).toEqual({ problem: 'reasonRequired', field: 'reason:a' });
    expect(deductionBody(draft({ advances: [{ advanceId: 'a', decision: 'DIFERIR', reason: 'no' }] }))).toEqual({
      problem: 'reasonLength',
      field: 'reason:a'
    });
    expect(deductionBody(draft({ advances: [{ advanceId: 'a', decision: 'DIFERIR', reason: 'Se paga en enero' }] }))).toMatchObject({
      body: { advances: [{ advanceId: 'a', decision: 'DIFERIR', reason: 'Se paga en enero' }] }
    });
  });

  it('sends an empty list when every decision is cleared', () => {
    expect(deductionBody(draft({ advances: [{ advanceId: 'a', decision: null, reason: '' }] }))).toMatchObject({ body: { advances: [] } });
  });
});

describe('isrBody', () => {
  it('goes back to the rule with no amount or reference', () => {
    expect(isrBody({ mode: 'AUTOMATICO', amount: 5_000, reference: 'x' })).toEqual({
      body: { mode: 'AUTOMATICO', amount: null, reference: null }
    });
  });

  it('needs the amount (0 allowed) and a reference of 3 to 160 characters', () => {
    expect(isrBody({ mode: 'OPERADOR', amount: null, reference: 'Constancia' })).toEqual({ problem: 'amountRequired', field: 'amount' });
    expect(isrBody({ mode: 'OPERADOR', amount: 100_000_001, reference: 'Constancia' })).toEqual({
      problem: 'moneyInvalid',
      field: 'amount'
    });
    expect(isrBody({ mode: 'OPERADOR', amount: 0, reference: '' })).toEqual({ problem: 'referenceRequired', field: 'reference' });
    expect(isrBody({ mode: 'OPERADOR', amount: 0, reference: 'ab' })).toEqual({ problem: 'textLength', field: 'reference' });
    expect(isrBody({ mode: 'OPERADOR', amount: 0, reference: 'x'.repeat(161) })).toEqual({ problem: 'textLength', field: 'reference' });
    expect(isrBody({ mode: 'OPERADOR', amount: 12_000, reference: ' Constancia 7 ' })).toEqual({
      body: { mode: 'OPERADOR', amount: 12_000, reference: 'Constancia 7' }
    });
  });
});
