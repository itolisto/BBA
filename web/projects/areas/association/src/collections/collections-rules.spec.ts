import { describe, expect, it } from 'vitest';
import {
  collectionBlock,
  lastManualPayment,
  mayDecideExceptions,
  needsReason,
  nextInstalment,
  paymentVersion,
  voidBlock
} from './collections-rules';

const loan = (status: string, extra: object = {}) => ({ status, openLot: null, exceptions: [], ...extra }) as never;
const payment = (kind: string, status = 'REGISTRADO', createdBy = 'a') => ({ kind, status, createdBy }) as never;

describe("a loan's collections", () => {
  it('blocks a payment or an exception outside a live loan, in an open lot or with an open exception', () => {
    expect(collectionBlock(loan('VIGENTE'))).toBeNull();
    expect(collectionBlock(loan('PAGADO'))).toBe('STATUS');
    expect(collectionBlock(loan('VIGENTE', { openLot: { id: 'l' } }))).toBe('OPEN_LOT');
    expect(collectionBlock(loan('VIGENTE', { exceptions: [{ status: 'AUTORIZADA' }] }))).toBe('OPEN_EXCEPTION');
    expect(collectionBlock(loan('VIGENTE', { exceptions: [{ status: 'PENDIENTE' }] }))).toBe('OPEN_EXCEPTION');
    expect(collectionBlock(loan('VIGENTE', { exceptions: [{ status: 'REVOCADA' }, { status: 'RECHAZADA' }] }))).toBeNull();
  });

  it("reaches only the newest live payment, and never a lot's", () => {
    expect(lastManualPayment([payment('CUOTA', 'ANULADO'), payment('ABONO_CAPITAL'), payment('CUOTA')])?.kind).toBe('ABONO_CAPITAL');
    expect(lastManualPayment([payment('LOTE'), payment('CUOTA')])).toBeNull();
    expect(lastManualPayment([])).toBeNull();
    expect(lastManualPayment(null)).toBeNull();
  });

  it('explains why a void is disabled', () => {
    expect(voidBlock(payment('CUOTA'), loan('VIGENTE'), 'a')).toBe('RECORDER');
    expect(voidBlock(payment('CUOTA'), loan('VIGENTE'), 'b')).toBeNull();
    expect(voidBlock(payment('CUOTA'), loan('PAGADO'), 'b')).toBe('LOAN_PAID');
  });

  it('reads the version of a payment row only when the answer carries it', () => {
    expect(paymentVersion({ id: 'x' } as never)).toBeNull();
    expect(paymentVersion({ id: 'x', version: 2 } as never)).toBe(2);
  });

  it('finds the next instalment the live plan collects', () => {
    const plan = {
      instalments: [
        { number: 1, dueOn: '2026-01-30', payment: 100, status: 'TAKEN' },
        { number: 2, dueOn: '2026-02-28', payment: 100, status: 'OWED' },
        { number: 3, dueOn: '2026-03-30', payment: 100, status: 'PENDING' }
      ]
    } as never;
    expect(nextInstalment(plan)).toEqual({ number: 2, dueOn: '2026-02-28', payment: 100 });
    expect(nextInstalment(null)).toBeNull();
  });

  it('asks a reason only for an instalment below the planned amount', () => {
    expect(needsReason('CUOTA', 90, 100)).toBe(true);
    expect(needsReason('CUOTA', 100, 100)).toBe(false);
    expect(needsReason('ABONO_CAPITAL', 50, 100)).toBe(false);
    expect(needsReason('CUOTA', null, 100)).toBe(false);
  });

  it('knows who holds a deciding code', () => {
    expect(mayDecideExceptions((code) => code === 'association_exception.approve_unlimited')).toBe(true);
    expect(mayDecideExceptions(() => false)).toBe(false);
  });
});
