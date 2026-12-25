import { describe, expect, it } from 'vitest';
import { referenceProblem, refundListQuery, refundOffers, refundViewOf } from './refund-rules';
import { approvalAdvice, refundRefusalParams } from './refunds/refund-errors';

const session = { me: 'ana', canPrepare: true, canApprove: true, canVoid: true };
const refund = { status: 'PENDIENTE' as const, createdBy: 'luis', round: { id: 'r', requestedBy: { id: 'luis' } } };

describe('refund rules (UC-SAL-060..067)', () => {
  it('reads the list from the URL, dropping what the API would refuse', () => {
    expect(refundListQuery({ estado: 'PENDIENTE', desde: '2026-12-02', hasta: '2026-12-01', orden: 'x', q: '  RCL ' }, 50)).toEqual({
      status: ['PENDIENTE'],
      from: '2026-12-02',
      q: 'RCL',
      sort: '-refundDate',
      page: 1,
      size: 50
    });
    expect(refundViewOf('porReembolsar')).toBe('porReembolsar');
    expect(refundViewOf('otra')).toBe('lista');
  });

  it('takes digits for a cheque and letters too for a transfer', () => {
    expect(referenceProblem('CHEQUE', ' 1045 ')).toBeNull();
    expect(referenceProblem('CHEQUE', 'A-1')).toBe('cheque');
    expect(referenceProblem('TRANSFERENCIA', 'TRF 1/2-A')).toBeNull();
    expect(referenceProblem('TRANSFERENCIA', 'x_1')).toBe('transfer');
    expect(referenceProblem('TRANSFERENCIA', ' ')).toBe('required');
  });

  it('words a refusal: cents as money, numbers as one list, and why an approval no longer serves', () => {
    const say = (key: string) => key;
    expect(refundRefusalParams({ code: 'SAL_REFUND_CHEQUE_UNCONFIRMED', params: { available: 1500, receipts: ['A', 'B'] } }, say)).toEqual({
      available: '15.00',
      receipts: 'A, B'
    });
    const refused = {
      code: 'VALIDATION_FAILED',
      fieldErrors: [{ field: 'refundDate', code: 'OUT_OF_RANGE', params: { min: '2026-12-05' } }]
    };
    expect(approvalAdvice(refused)).toEqual({ key: 'sales.customerRefund.adviceDate', params: { min: '05/12/2026' } });
    expect(approvalAdvice({ code: 'VERSION_CONFLICT', fieldErrors: [] })).toBeNull();
  });

  it('bars the preparer, the confirmer and, for a void, the approver', () => {
    expect(refundOffers(refund, session)).toMatchObject({ decide: true, approveBarred: null, withdraw: false, void: false });
    expect(refundOffers({ ...refund, createdBy: 'ana' }, session)).toMatchObject({
      approveBarred: 'SUBMITTER',
      rejectBarred: true,
      withdraw: true
    });
    expect(refundOffers({ ...refund, barred: { role: 'CONFIRMER' } }, session)).toMatchObject({
      approveBarred: 'CONFIRMER',
      rejectBarred: false
    });
    const posted = { ...refund, status: 'CONTABILIZADO' as const };
    expect(refundOffers(posted, session)).toMatchObject({ decide: false, void: true, voidBarred: false });
    expect(refundOffers({ ...posted, round: { ...posted.round, decidedBy: { id: 'ana' } } }, session).voidBarred).toBe(true);
    expect(refundOffers({ ...posted, createdBy: 'ana' }, session).voidBarred).toBe(true);
  });
});
