import { allowedMethods, mayVoid, methodRefusal, payeeState, referenceError, viewOf } from './disbursement-rules';

const payee = (over: Partial<{ verified: boolean; changedSinceOrder: boolean }> = {}) => ({
  accountNumber: '****1234',
  accountType: 'MONETARIA',
  bankName: 'Banco',
  verified: true,
  changedSinceOrder: false,
  ...over
});

describe('the payee state and the methods an order allows (UC-ASO-052, UC-ASO-053)', () => {
  it('reads the state from the order', () => {
    expect(payeeState(null)).toBe('NONE');
    expect(payeeState(undefined)).toBe('NONE');
    expect(payeeState(payee({ verified: false }))).toBe('UNVERIFIED');
    expect(payeeState(payee({ changedSinceOrder: true }))).toBe('CHANGED');
    // A changed account is the more serious state even when it is also unverified.
    expect(payeeState(payee({ verified: false, changedSinceOrder: true }))).toBe('CHANGED');
    expect(payeeState(payee())).toBe('READY');
  });

  it('always allows the cheque and a transfer only for verified, unchanged details', () => {
    expect(allowedMethods('READY')).toEqual(['CHEQUE', 'ACH', 'ELECTRONICO']);
    for (const state of ['NONE', 'UNVERIFIED', 'CHANGED'] as const) expect(allowedMethods(state)).toEqual(['CHEQUE']);
    expect(methodRefusal('ACH', 'UNVERIFIED')).toBe('UNVERIFIED');
    expect(methodRefusal('CHEQUE', 'NONE')).toBeNull();
    expect(methodRefusal('ELECTRONICO', 'READY')).toBeNull();
  });
});

describe('referenceError (BR-PAY-016)', () => {
  it('takes a cheque of 1 to 20 digits', () => {
    expect(referenceError('CHEQUE', '12345')).toBeNull();
    expect(referenceError('CHEQUE', '1'.repeat(20))).toBeNull();
    expect(referenceError('CHEQUE', '1'.repeat(21))).toBe('CHEQUE_FORMAT');
    expect(referenceError('CHEQUE', 'A123')).toBe('CHEQUE_FORMAT');
  });

  it('takes a transfer of 3 to 40 characters and refuses an empty one', () => {
    expect(referenceError('ACH', 'AB')).toBe('TRANSFER_LENGTH');
    expect(referenceError('ACH', 'ABC')).toBeNull();
    expect(referenceError('ELECTRONICO', 'x'.repeat(40))).toBeNull();
    expect(referenceError('ELECTRONICO', 'x'.repeat(41))).toBe('TRANSFER_LENGTH');
    expect(referenceError('ACH', '   ')).toBe('REQUIRED');
  });
});

describe('the void (UC-ASO-054) and the page views', () => {
  it('is open while no payment is applied to a live disbursement', () => {
    expect(mayVoid({ status: 'REGISTRADO', paymentsApplied: 0 })).toBe(true);
    expect(mayVoid({ status: 'REGISTRADO', paymentsApplied: 1 })).toBe(false);
  });

  it('reads the view from the query and falls back to the orders', () => {
    expect(viewOf('desembolsados')).toBe('desembolsados');
    expect(viewOf('otra')).toBe('ordenes');
    expect(viewOf(undefined)).toBe('ordenes');
  });
});
