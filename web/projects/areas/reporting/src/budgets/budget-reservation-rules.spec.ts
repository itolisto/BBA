import { describe, expect, it } from 'vitest';
import { type ReservationDraft, draftReady, mayRelease, monthOf, reservationBody, startMonth, statusOf } from './budget-reservation-rules';

const ME = '0193a5c2-8a00-7b10-9c01-000000000001';
const OTHER = '0193a5c2-8a00-7b10-9c01-000000000002';
const ACCOUNT = '0193a5c2-8a00-7b10-9c01-0000000000a1';

const draft = (extra: Partial<ReservationDraft> = {}): ReservationDraft => ({
  year: 2026,
  month: 12,
  accountId: ACCOUNT,
  costCenterId: null,
  businessLineId: null,
  amount: 150_000,
  reference: ' OC-2026-000041 ',
  documentType: null,
  documentId: null,
  ...extra
});

const row = (status: 'PENDIENTE' | 'LIBERADA', by: string) => ({ status, createdBy: { id: by } });

describe('mayRelease (BR-REP-033)', () => {
  it('lets the creator and a holder of budget.approve release a pending reservation', () => {
    expect(mayRelease(row('PENDIENTE', ME), ME, () => false)).toBe(true);
    expect(mayRelease(row('PENDIENTE', OTHER), ME, (code) => code === 'budget.approve')).toBe(true);
    expect(mayRelease(row('PENDIENTE', OTHER), ME, () => false)).toBe(false);
  });

  it('never releases a released one', () => {
    expect(mayRelease(row('LIBERADA', ME), ME, () => true)).toBe(false);
  });
});

describe('the reservation form (UC-REP-042)', () => {
  it('is ready with a month, an account, an amount in range and a reference', () => {
    expect(draftReady(draft())).toBe(true);
    expect(draftReady(draft({ month: null }))).toBe(false);
    expect(draftReady(draft({ accountId: null }))).toBe(false);
    expect(draftReady(draft({ amount: 0 }))).toBe(false);
    expect(draftReady(draft({ amount: 3_000_000_000_001 }))).toBe(false);
    expect(draftReady(draft({ reference: '   ' }))).toBe(false);
    expect(draftReady(draft({ reference: 'x'.repeat(81) }))).toBe(false);
  });

  it('wants both parts of a document or neither', () => {
    expect(draftReady(draft({ documentType: 'PURCHASE_ORDER' }))).toBe(false);
    expect(draftReady(draft({ documentType: 'PURCHASE_ORDER', documentId: ACCOUNT }))).toBe(true);
  });

  it('sends the reference trimmed and the document only when named', () => {
    expect(reservationBody(draft())).toEqual({
      year: 2026,
      month: 12,
      cell: { accountId: ACCOUNT, costCenterId: null, businessLineId: null },
      amount: 150_000,
      reference: 'OC-2026-000041'
    });
    expect(reservationBody(draft({ documentType: 'SUPPLIER_INVOICE', documentId: OTHER })).document).toEqual({
      type: 'SUPPLIER_INVOICE',
      id: OTHER
    });
  });
});

describe('the address of the list', () => {
  it('reads a known status and month and nothing else', () => {
    expect(statusOf('PENDIENTE')).toBe('PENDIENTE');
    expect(statusOf('OTRO')).toBeNull();
    expect(monthOf('3')).toBe(3);
    expect(monthOf('13')).toBeNull();
    expect(monthOf(undefined)).toBeNull();
  });

  it('starts the form on the current month of the current year, else January', () => {
    expect(startMonth(2026, '2026-12-14')).toBe(12);
    expect(startMonth(2029, '2026-12-14')).toBe(1);
  });
});
