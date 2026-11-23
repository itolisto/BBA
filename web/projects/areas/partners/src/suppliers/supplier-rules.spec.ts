import type { RoundView, SupplierResponse } from '@bba/api';
import {
  actionsOf,
  barredReason,
  missingQualifications,
  normaliseNit,
  peopleOf,
  restartsApproval,
  stoppedSensitive
} from './supplier-rules';

const supplier = (fields: Partial<SupplierResponse>): SupplierResponse =>
  ({
    fiscalVerified: true,
    legalDocsReviewed: true,
    dueDiligenceDone: true,
    conflictOfInterestReviewed: true,
    bankVerified: true,
    paymentMethod: 'TRANSFERENCIA',
    usualPurchaseType: 'INVENTARIO',
    debitAccount: null,
    ...fields
  }) as SupplierResponse;

const round = (steps: [string, string][]): RoundView =>
  ({
    number: 1,
    status: 'OPEN',
    openedAt: '',
    closedAt: null,
    steps: steps.map(([kind, id]) => ({ kind, actor: { id, name: id }, occurredAt: '', reason: null }))
  }) as RoundView;

describe('supplier rules', () => {
  it('restarts approval on a sensitive change or any change of a rejected supplier (BR-SUP-001)', () => {
    expect(restartsApproval('ACTIVO', ['phone', 'products'])).toBe(false);
    expect(restartsApproval('ACTIVO', ['phone', 'bankAccountNumber'])).toBe(true);
    expect(restartsApproval('PENDIENTE_APROBACION', ['creditDays'])).toBe(true);
    for (const field of ['isrRegime', 'isrWithholdingMode', 'isrPaidDirectly', 'vatRegime', 'payablesAccountId', 'vatCreditAccountId']) {
      expect(restartsApproval('ACTIVO', [field])).toBe(true);
    }
    expect(restartsApproval('ACTIVO', ['debitAccountId', 'suggestedCostCenterId'])).toBe(false);
    expect(stoppedSensitive('INACTIVO', ['vatRegime'])).toBe(true);
    expect(restartsApproval('RECHAZADO', ['description'])).toBe(true);
    expect(restartsApproval('RECHAZADO', [])).toBe(false);
    expect(restartsApproval(null, ['nit'])).toBe(false);
    expect(restartsApproval('BLOQUEADO', ['nit'])).toBe(false);
    expect(stoppedSensitive('BLOQUEADO', ['nit'])).toBe(true);
    expect(stoppedSensitive('INACTIVO', ['phone'])).toBe(false);
    expect(stoppedSensitive('ACTIVO', ['nit'])).toBe(false);
  });

  it('lists what validation needs, in the API order (BR-SUP-006)', () => {
    expect(missingQualifications(supplier({}))).toEqual([]);
    expect(
      missingQualifications(
        supplier({
          fiscalVerified: false,
          legalDocsReviewed: false,
          dueDiligenceDone: false,
          conflictOfInterestReviewed: false,
          bankVerified: false,
          usualPurchaseType: 'GASTO'
        })
      )
    ).toEqual(['FISCAL_VERIFIED', 'LEGAL_DOCS', 'DUE_DILIGENCE', 'CONFLICT_OF_INTEREST', 'BANK_VERIFIED', 'DEBIT_ACCOUNT']);
    expect(missingQualifications(supplier({ paymentMethod: 'CHEQUE', bankVerified: false }))).toEqual([]);
  });

  it('bars the submitter, an editor and, for approval, the validator (BR-APR-002)', () => {
    const people = peopleOf(
      round([
        ['SUBMIT', 'a'],
        ['EDIT', 'e'],
        ['VALIDATE', 'v']
      ])
    );
    expect(barredReason('VALIDATE', 'a', people)).toBe('SUBMITTER');
    expect(barredReason('REJECT', 'e', people)).toBe('EDITOR');
    expect(barredReason('APPROVE', 'v', people)).toBe('VALIDATOR');
    expect(barredReason('REJECT', 'v', people)).toBeNull();
    expect(barredReason('APPROVE', 'x', people)).toBeNull();
    expect(barredReason('APPROVE', null, people)).toBeNull();
    expect(peopleOf(undefined).submitter).toBeNull();
  });

  it('offers the actions of each status (BR-SUP-003)', () => {
    expect(actionsOf('PENDIENTE_VALIDACION')).toEqual({
      validate: true,
      approve: false,
      reject: true,
      deactivate: false,
      reactivate: false
    });
    expect(actionsOf('ACTIVO')).toEqual({ validate: false, approve: false, reject: false, deactivate: true, reactivate: false });
    expect(actionsOf('BLOQUEADO').reactivate).toBe(true);
    expect(actionsOf('RECHAZADO')).toEqual({ validate: false, approve: false, reject: false, deactivate: false, reactivate: false });
  });

  it('normalises a NIT as the API does (BR-SUP-007)', () => {
    expect(normaliseNit('1234567-k')).toBe('1234567K');
    expect(normaliseNit(' 45.871.236 ')).toBe('45871236');
  });
});
