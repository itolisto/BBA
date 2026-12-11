import { describe, expect, it } from 'vitest';
import { repayableCashiers, repaymentBody, repaymentVoidBar } from './repayment-rules';

const person = (id: string, name: string | null = id) => ({ id, name });

describe('repayableCashiers (UC-POS-017)', () => {
  it('offers the cashiers who owe, never the recorder, by name', () => {
    const rows = [
      { cashier: person('c', 'Carla'), balance: 500 },
      { cashier: person('me', 'Yo'), balance: 900 },
      { cashier: person('a', 'Ana'), balance: 2000 },
      { cashier: person('z', 'Zoe'), balance: 0 }
    ];
    expect(repayableCashiers(rows, 'me')).toEqual([
      { id: 'a', name: 'Ana', balance: 2000 },
      { id: 'c', name: 'Carla', balance: 500 }
    ]);
  });
});

describe('repaymentVoidBar (UC-POS-019)', () => {
  const repayment = { status: 'REGISTRADO' as const, createdBy: person('rec'), cashier: person('debtor') };

  it('bars its author and its debtor, and no one else', () => {
    expect(repaymentVoidBar(repayment, 'rec')).toBe('AUTHOR');
    expect(repaymentVoidBar(repayment, 'debtor')).toBe('DEBTOR');
    expect(repaymentVoidBar(repayment, 'other')).toBeNull();
  });
});

describe('repaymentBody (UC-POS-017)', () => {
  it('leaves out an empty reason and the dimensions not chosen', () => {
    expect(
      repaymentBody({
        cashierId: 'c',
        sessionId: 's',
        amount: 1000,
        reason: '  ',
        costCenterId: null,
        businessLineId: 'bl',
        projectId: null
      })
    ).toEqual({ cashierId: 'c', sessionId: 's', amount: 1000, businessLineId: 'bl' });
  });

  it('trims the reason', () => {
    expect(
      repaymentBody({
        cashierId: 'c',
        sessionId: 's',
        amount: 1,
        reason: ' Pago parcial ',
        costCenterId: null,
        businessLineId: null,
        projectId: null
      }).reason
    ).toBe('Pago parcial');
  });
});
