import { describe, expect, it } from 'vitest';
import { regularisationActionsOf, regularisationBody, regularisationListQuery, regularisationVoidNote } from './regularisation-rules';

const ID = '0b6d3c55-6f7e-4f0a-9d3c-1c2b3a4d5e6f';
const all = () => true;
const only =
  (...codes: string[]) =>
  (code: string) =>
    codes.includes(code);

describe('regularisationListQuery (UC-PAY-057)', () => {
  it('reads the URL, dropping what the API would refuse', () => {
    expect(regularisationListQuery({}, 50)).toEqual({ sort: '-noteDate', page: 1, size: 50 });
    expect(
      regularisationListQuery(
        {
          estado: 'CONTABILIZADA,NADA',
          tipo: 'ABONO',
          proveedor: ID,
          desde: '2026-12-01',
          hasta: '2026-11-01',
          q: ' REG ',
          orden: 'amount'
        },
        20
      )
    ).toEqual({
      status: ['CONTABILIZADA'],
      kind: 'ABONO',
      supplierId: ID,
      from: '2026-12-01',
      q: 'REG',
      sort: 'amount',
      page: 1,
      size: 20
    });
    expect(regularisationListQuery({ tipo: 'OTRO', proveedor: '1', orden: 'reason', pagina: '4' }, 50)).toEqual({
      sort: '-noteDate',
      page: 4,
      size: 50
    });
  });
});

describe('regularisationBody (UC-PAY-054)', () => {
  it('trims the reason to one line and leaves empty dimensions out', () => {
    expect(
      regularisationBody({
        supplierId: 's',
        kind: 'CARGO',
        noteDate: '2026-12-10',
        branchId: 'b',
        accountId: 'a',
        amount: 12500,
        reason: '  Saldo\n  a favor  ',
        costCenterId: null,
        businessLineId: 'bl',
        projectId: null
      })
    ).toEqual({
      supplierId: 's',
      kind: 'CARGO',
      noteDate: '2026-12-10',
      branchId: 'b',
      accountId: 'a',
      amount: 12500,
      reason: 'Saldo a favor',
      businessLineId: 'bl'
    });
  });
});

describe('regularisationActionsOf (UC-PAY-055, UC-PAY-056, UC-PAY-059)', () => {
  const note = (status: 'PENDIENTE_APROBACION' | 'CONTABILIZADA' | 'RECHAZADA', held = 0) => ({
    status,
    held,
    requestedBy: { id: 'u1', name: 'Ana' }
  });

  it('offers approval and rejection on a pending note, barred for its requester', () => {
    expect(regularisationActionsOf(note('PENDIENTE_APROBACION'), 'u2', all)).toMatchObject({
      approve: { show: true, barred: false },
      reject: { show: true, barred: false },
      void: { show: false }
    });
    expect(regularisationActionsOf(note('PENDIENTE_APROBACION'), 'u1', all).approve).toEqual({ show: true, barred: true });
    expect(regularisationActionsOf(note('PENDIENTE_APROBACION'), 'u2', only('supplier_regularisation.void')).approve).toEqual({
      show: false
    });
  });

  it('offers the void on a posted note, barred for its requester and while a payment holds it', () => {
    expect(regularisationActionsOf(note('CONTABILIZADA'), 'u2', all).void).toEqual({ show: true, barred: false });
    expect(regularisationActionsOf(note('CONTABILIZADA'), 'u1', all).void).toEqual({ show: true, barred: true });
    expect(regularisationActionsOf(note('CONTABILIZADA', 5000), 'u2', all).void).toEqual({ show: true, barred: true });
    expect(regularisationActionsOf(note('RECHAZADA'), 'u2', all)).toMatchObject({ approve: { show: false }, void: { show: false } });
  });

  it('says why the void is barred', () => {
    const held = note('CONTABILIZADA', 5000);
    expect(regularisationVoidNote(held, 'u2', { show: true, barred: true })).toBe('HELD');
    expect(regularisationVoidNote(note('CONTABILIZADA'), 'u1', { show: true, barred: true })).toBe('AUTHOR');
    expect(regularisationVoidNote(note('CONTABILIZADA'), 'u2', { show: true, barred: false })).toBeNull();
  });
});
