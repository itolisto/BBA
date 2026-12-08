import partners from '../../i18n/es.json';
import { roleOnly } from '../common/role-siblings';
import type { AccountResponse, RoundView, SupplierResponse, SystemAccountResponse } from '@bba/api';
import {
  actionsOf,
  barredReason,
  creditUse,
  supplierAccountOptions,
  documentSize,
  documentTypeAllowed,
  missingQualifications,
  normaliseCountry,
  normaliseForeignTaxId,
  normaliseNit,
  openWorkMessage,
  originPrefill,
  payablesRole,
  peopleOf,
  restartsApproval,
  stoppedSensitive,
  vatRegimesOf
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
    const changes = (...fields: string[]): Record<string, unknown> => Object.fromEntries(fields.map((field) => [field, 'x']));
    expect(restartsApproval('ACTIVO', changes('phone', 'products'))).toBe(false);
    expect(restartsApproval('ACTIVO', changes('phone', 'bankAccountNumber'))).toBe(true);
    expect(restartsApproval('PENDIENTE_APROBACION', changes('creditDays'))).toBe(true);
    for (const field of ['isrRegime', 'isrWithholdingMode', 'isrPaidDirectly', 'vatRegime', 'payablesAccountId', 'vatCreditAccountId']) {
      expect(restartsApproval('ACTIVO', changes(field))).toBe(true);
    }
    expect(restartsApproval('ACTIVO', changes('debitAccountId', 'suggestedCostCenterId'))).toBe(false);
    expect(stoppedSensitive('INACTIVO', changes('vatRegime'))).toBe(true);
    expect(restartsApproval('RECHAZADO', changes('description'))).toBe(true);
    expect(restartsApproval('RECHAZADO', {})).toBe(false);
    expect(restartsApproval(null, changes('nit'))).toBe(false);
    expect(restartsApproval('BLOQUEADO', changes('nit'))).toBe(false);
    expect(stoppedSensitive('BLOQUEADO', changes('nit'))).toBe(true);
    expect(stoppedSensitive('INACTIVO', changes('phone'))).toBe(false);
    expect(stoppedSensitive('ACTIVO', changes('nit'))).toBe(false);
  });

  it('treats a verification mark switched on as sensitive, switched off as not (BR-SUP-001, 2026-11-24)', () => {
    for (const mark of ['bankVerified', 'fiscalVerified']) {
      expect(restartsApproval('ACTIVO', { [mark]: true })).toBe(true);
      expect(restartsApproval('ACTIVO', { [mark]: false })).toBe(false);
      expect(restartsApproval('PENDIENTE_VALIDACION', { [mark]: true })).toBe(true);
      expect(stoppedSensitive('INACTIVO', { [mark]: true })).toBe(true);
      expect(stoppedSensitive('INACTIVO', { [mark]: false })).toBe(false);
    }
    expect(restartsApproval('ACTIVO', { phone: '1', bankVerified: false })).toBe(false);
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

  it('shows the system account for the IVA roles only', () => {
    expect(roleOnly('VAT_CREDIT')).toBe(true);
    expect(roleOnly('VAT_DEBIT')).toBe(true);
    expect(roleOnly('SUPPLIERS')).toBe(false);
    expect(roleOnly('RECEIVABLES')).toBe(false);
    expect(roleOnly('SALES')).toBe(false);
  });

  it('normalises a NIT as the API does (BR-SUP-007)', () => {
    expect(normaliseNit('1234567-k')).toBe('1234567K');
    expect(normaliseNit(' 45.871.236 ')).toBe('45871236');
  });

  it('drops the leading zeros of a NIT, as the API does since 2026-11-24 (BR-SUP-007, BR-CLI-002)', () => {
    expect(normaliseNit('0001234567-k')).toBe('1234567K');
    expect(normaliseNit('0045871236')).toBe('45871236');
    expect(normaliseNit('1002003')).toBe('1002003');
    expect(normaliseNit('000')).toBe('');
  });

  it('says "Utilizado" against the limit, none for no limit or a limit in dollars (UC-SUP-002, BR-PAY-003)', () => {
    expect(creditUse(500_00, 0, 'GTQ')).toEqual({ kind: 'unlimited' });
    expect(creditUse(500_00, 1000_00, 'USD')).toEqual({ kind: 'foreign' });
    expect(creditUse(0, 1000_00, 'GTQ')).toEqual({ kind: 'used', percent: 0, over: false });
    expect(creditUse(999_99, 1000_00, 'GTQ')).toEqual({ kind: 'used', percent: 99, over: false });
    expect(creditUse(1000_00, 1000_00, 'GTQ')).toEqual({ kind: 'used', percent: 100, over: false });
    expect(creditUse(1500_00, 1000_00, 'GTQ')).toEqual({ kind: 'used', percent: 150, over: true });
  });

  describe('the payables and IVA credit pickers (BR-SUP-010)', () => {
    const account = (id: string, parentId: string | null, fields: Partial<AccountResponse> = {}): AccountResponse =>
      ({ id, code: id, name: `Cuenta ${id}`, parentId, role: 'POSTING', status: 'ACTIVE', ...fields }) as AccountResponse;
    const accounts = [
      account('suppliers', 'g211'),
      account('sibling', 'g211'),
      account('inactive', 'g211', { status: 'INACTIVE' }),
      account('grouping', 'g211', { role: 'GROUP' }),
      account('other-role', 'g211'),
      account('bank', 'g211'),
      account('elsewhere', 'g612'),
      account('vat', 'g112')
    ];
    const system = (roles: Record<string, string | null>): SystemAccountResponse[] =>
      Object.entries(roles).map(
        ([role, id]) => ({ role, account: id ? { id, code: id, name: id } : null }) as unknown as SystemAccountResponse
      );
    const values = (options: { value: string }[] | null) => options?.map((option) => option.value) ?? null;

    it("offers the role's account and its active posting siblings, not another role's or a bank's", () => {
      const roles = system({ SUPPLIERS: 'suppliers', CASH: 'other-role', VAT_CREDIT: 'vat' });
      expect(values(supplierAccountOptions(accounts, 'SUPPLIERS', roles, new Set(['bank']), null))).toEqual(['suppliers', 'sibling']);
    });

    it('offers no IVA credit account to choose, only the one a supplier was saved with (BR-SUP-010, 2026-11-24)', () => {
      const ivaAccounts = [...accounts, account('vat-sibling', 'g112')];
      const roles = system({ SUPPLIERS: 'suppliers', VAT_CREDIT: 'vat' });
      // The role's account is the system account the dialog shows; a sibling of it is never offered.
      expect(values(supplierAccountOptions(ivaAccounts, 'VAT_CREDIT', roles, new Set(), null))).toEqual([]);
      expect(values(supplierAccountOptions(ivaAccounts, 'VAT_CREDIT', roles, new Set(), 'vat-sibling'))).toEqual(['vat-sibling']);
      expect(values(supplierAccountOptions(ivaAccounts, 'VAT_CREDIT', null, new Set(), 'vat'))).toEqual(['vat']);
    });

    it("keeps the supplier's current account, offers none while the role names none, and gives up without the system accounts", () => {
      const roles = system({ SUPPLIERS: 'suppliers', CASH: 'other-role' });
      expect(values(supplierAccountOptions(accounts, 'SUPPLIERS', roles, new Set(['bank']), 'elsewhere'))).toEqual([
        'suppliers',
        'sibling',
        'elsewhere'
      ]);
      expect(values(supplierAccountOptions(accounts, 'VAT_CREDIT', roles, new Set(), null))).toEqual([]);
      expect(supplierAccountOptions(accounts, 'SUPPLIERS', null, new Set(), null)).toBeNull();
    });

    it("offers an EXTERIOR supplier no payables account to choose: the role SUPPLIERS_FOREIGN's (BR-SUP-010 as widened)", () => {
      const roles = system({ SUPPLIERS: 'suppliers', SUPPLIERS_FOREIGN: 'sibling' });
      expect(roleOnly('SUPPLIERS_FOREIGN')).toBe(true);
      expect(values(supplierAccountOptions(accounts, 'SUPPLIERS_FOREIGN', roles, new Set(), null))).toEqual([]);
      expect(values(supplierAccountOptions(accounts, 'SUPPLIERS_FOREIGN', roles, new Set(), 'sibling'))).toEqual(['sibling']);
    });
  });

  describe('the origin (BR-SUP-022, BR-SUP-008; slice T-SUP)', () => {
    it('normalises a foreign tax id and a country as the API stores them', () => {
      expect(normaliseForeignTaxId(' ab-12.3/4 ')).toBe('AB1234');
      expect(normaliseCountry(' us ')).toBe('US');
    });

    it('pre-fills an EXTERIOR supplier and leaves a LOCAL one its regimes to choose', () => {
      expect(originPrefill('EXTERIOR')).toEqual({ country: null, currency: 'USD', isrRegime: 'NO_RESIDENTE', vatRegime: 'NO_APLICA' });
      expect(originPrefill('LOCAL')).toEqual({ country: 'GT', currency: 'GTQ', isrRegime: null, vatRegime: null });
    });

    it('allows IVA NO_APLICA only from abroad and names the payables role by origin', () => {
      expect(vatRegimesOf('LOCAL')).not.toContain('NO_APLICA');
      expect(vatRegimesOf('EXTERIOR')).toContain('NO_APLICA');
      expect(payablesRole('LOCAL')).toBe('SUPPLIERS');
      expect(payablesRole('EXTERIOR')).toBe('SUPPLIERS_FOREIGN');
    });

    it('restarts approval on a change of the country or the foreign tax id (BR-SUP-001)', () => {
      expect(restartsApproval('ACTIVO', { country: 'MX' })).toBe(true);
      expect(restartsApproval('ACTIVO', { foreignTaxId: 'X1' })).toBe(true);
    });
  });

  describe('the documents (BR-SUP-020)', () => {
    it('allows a PDF and the three image types only', () => {
      expect(['application/pdf', 'image/jpeg', 'image/png', 'image/webp'].every(documentTypeAllowed)).toBe(true);
      expect(documentTypeAllowed('application/msword')).toBe(false);
      expect(documentTypeAllowed('')).toBe(false);
    });

    it('says a size in decimal units', () => {
      expect(documentSize(820)).toBe('820 B');
      expect(documentSize(34_400)).toBe('34 KB');
      expect(documentSize(2_400_000)).toBe('2.4 MB');
    });
  });

  describe('the open work that keeps a supplier from stopping (UC-SUP-008 E6)', () => {
    // The area's real catalogue, interpolated as ngx-translate does.
    const t = (key: string, params: Record<string, unknown> = {}): string => {
      const text = key.split('.').reduce<unknown>((node, part) => (node as Record<string, unknown>)[part], partners);
      return (text as string).replace(/{{\s*(\w+)\s*}}/g, (_, name: string) => String(params[name]));
    };

    it('names the open orders only, singular or plural', () => {
      expect(openWorkMessage(1, 0, t)).toBe(
        'El proveedor tiene 1 orden de compra abierta: no se puede inactivar ni bloquear mientras la tenga.'
      );
      expect(openWorkMessage(3, 0, t)).toBe(
        'El proveedor tiene 3 órdenes de compra abiertas: no se puede inactivar ni bloquear mientras las tenga.'
      );
    });

    it('names the waiting or rejected invoices only, never "0 órdenes"', () => {
      const one = openWorkMessage(0, 1, t);
      expect(one).toBe(
        'El proveedor tiene 1 factura por autorizar o con diferencia rechazada: no se puede inactivar ni bloquear mientras la tenga.'
      );
      expect(one).not.toContain('órdenes');
      expect(openWorkMessage(0, 2, t)).toContain('2 facturas por autorizar o con diferencia rechazada:');
    });

    it('joins both parts when both are above 0', () => {
      expect(openWorkMessage(1, 1, t)).toBe(
        'El proveedor tiene 1 orden de compra abierta y 1 factura por autorizar o con diferencia rechazada: no se puede inactivar ' +
          'ni bloquear mientras las tenga.'
      );
      expect(openWorkMessage(2, 3, t)).toBe(
        'El proveedor tiene 2 órdenes de compra abiertas y 3 facturas por autorizar o con diferencia rechazada: no se puede ' +
          'inactivar ni bloquear mientras las tenga.'
      );
    });
  });
});
