import type { AccountResponse, CustomerResponse, RoundView, SystemAccountResponse } from '@bba/api';
import {
  ALL_SEGMENTS,
  type CustomerSegment,
  SEGMENTS,
  actionsOf,
  codeRequired,
  creditAllowed,
  cuiAllowed,
  currentRound,
  customerAccountOptions,
  missingQualifications,
  normaliseCui,
  owedBack,
  rejectionOf,
  restartsApproval,
  sensitiveChange,
  stoppedSensitive,
  timelineOf
} from './customer-rules';

const customer = (fields: Partial<CustomerResponse>): CustomerResponse =>
  ({
    status: 'ACTIVO',
    finalConsumer: false,
    fiscalVerified: true,
    vatExempt: false,
    exemptionValidUntil: null,
    ...fields
  }) as CustomerResponse;

const round = (status: RoundView['status'], steps: [string, string, string?][], number = 1): RoundView =>
  ({
    number,
    status,
    openedAt: '2026-11-24T10:00:00Z',
    closedAt: null,
    steps: steps.map(([kind, name, reason]) => ({
      kind,
      actor: { id: name, name },
      occurredAt: '2026-11-24T10:00:00Z',
      reason: reason ?? null
    }))
  }) as RoundView;

const changes = (...fields: string[]): Record<string, unknown> => Object.fromEntries(fields.map((field) => [field, 'x']));

describe('customer rules', () => {
  it('restarts approval on a sensitive change or any change of a rejected customer (BR-CLI-004)', () => {
    expect(restartsApproval('ACTIVO', changes('phone', 'customerType'))).toBe(false);
    expect(restartsApproval('ACTIVO', changes('phone', 'creditLimit'))).toBe(true);
    for (const field of ['nit', 'creditEnabled', 'creditDays', 'vatExempt', 'exemptionDocument', 'exemptionValidUntil']) {
      expect(restartsApproval('ACTIVO', changes(field))).toBe(true);
    }
    for (const field of [
      'receivablesAccountId',
      'salesAccountId',
      'vatDebitAccountId',
      'defaultBranchId',
      'costCenterId',
      'businessLineId',
      'projectId'
    ]) {
      expect(restartsApproval('PENDIENTE_APROBACION', changes(field))).toBe(true);
    }
    expect(restartsApproval('RECHAZADO', changes('address'))).toBe(true);
    expect(restartsApproval('ACTIVO', {})).toBe(false);
    expect(restartsApproval(null, changes('nit'))).toBe(false);
  });

  it('counts the segment, the employee code and the id kind as sensitive (BR-CLI-004 as revised by T-AR)', () => {
    expect(sensitiveChange({ segment: 'SOCIO' })).toBe(true);
    expect(sensitiveChange({ employeeCode: 'E-1' })).toBe(true);
    expect(sensitiveChange({ employeeCode: null })).toBe(true);
    expect(sensitiveChange({ idKind: 'CUI' })).toBe(true);
    expect(restartsApproval('ACTIVO', { segment: 'INSTITUCIONAL', phone: '2300-0000' })).toBe(true);
    expect(stoppedSensitive('INACTIVO', { segment: 'SOCIO' })).toBe(true);
    expect(restartsApproval('BLOQUEADO', { segment: 'SOCIO' })).toBe(false);
  });

  it('allows credit, asks for the code and offers a CUI by segment and type (BR-CLI-013, BR-CLI-002)', () => {
    expect(SEGMENTS).not.toContain('ANTERIOR');
    expect(ALL_SEGMENTS.at(-1)).toBe('ANTERIOR');
    expect(['SOCIO', 'INSTITUCIONAL'].every((s) => creditAllowed(s as CustomerSegment))).toBe(true);
    expect(creditAllowed('ANTERIOR', true)).toBe(true);
    expect(creditAllowed('ANTERIOR')).toBe(false);
    expect(creditAllowed('EMPLEADO')).toBe(false);
    expect(creditAllowed('PUBLICO')).toBe(false);
    expect(codeRequired('SOCIO')).toBe(true);
    expect(codeRequired('EMPLEADO')).toBe(false);
    expect(cuiAllowed('PERSONA')).toBe(true);
    expect(cuiAllowed('EMPRESA')).toBe(false);
    expect(normaliseCui('0101 23456-7890')).toBe('0101234567890');
  });

  it('counts the IVA withholding agent mark as sensitive both ways (BR-CLI-017, BR-CLI-004; slice 14f)', () => {
    expect(sensitiveChange({ vatWithholdingAgent: true })).toBe(true);
    expect(sensitiveChange({ vatWithholdingAgent: false })).toBe(true);
    expect(restartsApproval('ACTIVO', { vatWithholdingAgent: true })).toBe(true);
    expect(stoppedSensitive('INACTIVO', { vatWithholdingAgent: false })).toBe(true);
  });

  it('counts the fiscal mark switched on as sensitive, switched off as not', () => {
    expect(sensitiveChange({ fiscalVerified: true })).toBe(true);
    expect(sensitiveChange({ fiscalVerified: false })).toBe(false);
    expect(restartsApproval('ACTIVO', { fiscalVerified: false })).toBe(false);
  });

  it('refuses a sensitive change of a stopped customer instead of restarting it (UC-CLI-004 E6)', () => {
    expect(stoppedSensitive('BLOQUEADO', changes('creditLimit'))).toBe(true);
    expect(stoppedSensitive('INACTIVO', { fiscalVerified: true })).toBe(true);
    expect(stoppedSensitive('INACTIVO', changes('phone'))).toBe(false);
    expect(restartsApproval('INACTIVO', changes('creditLimit'))).toBe(false);
  });

  it('lists what validation needs, the exemption against today in Guatemala (BR-CLI-010)', () => {
    expect(missingQualifications(customer({}), '2026-11-24')).toEqual([]);
    expect(missingQualifications(customer({ fiscalVerified: false }), '2026-11-24')).toEqual(['FISCAL_VERIFIED']);
    const exempt = customer({ fiscalVerified: false, vatExempt: true, exemptionValidUntil: '2026-11-23' });
    expect(missingQualifications(exempt, '2026-11-24')).toEqual(['FISCAL_VERIFIED', 'EXEMPTION_EXPIRED']);
    expect(missingQualifications(customer({ vatExempt: true, exemptionValidUntil: '2026-11-24' }), '2026-11-24')).toEqual([]);
  });

  it('offers the actions of each status, and none but the edit to the consumer final', () => {
    expect(actionsOf(customer({ status: 'PENDIENTE_VALIDACION' }))).toEqual({
      validate: true,
      approve: false,
      reject: true,
      stop: false,
      reactivate: false
    });
    expect(actionsOf(customer({ status: 'PENDIENTE_APROBACION' })).approve).toBe(true);
    expect(actionsOf(customer({ status: 'ACTIVO' })).stop).toBe(true);
    expect(actionsOf(customer({ status: 'BLOQUEADO' })).reactivate).toBe(true);
    expect(actionsOf(customer({ status: 'RECHAZADO' }))).toEqual({
      validate: false,
      approve: false,
      reject: false,
      stop: false,
      reactivate: false
    });
    expect(actionsOf(customer({ status: 'ACTIVO', finalConsumer: true }))).toEqual({
      validate: false,
      approve: false,
      reject: false,
      stop: false,
      reactivate: false
    });
  });

  it('finds the current round and its rejection; the consumer final has neither', () => {
    const rejected = round(
      'REJECTED',
      [
        ['SUBMIT', 'A'],
        ['REJECT', 'B', 'Falta la constancia']
      ],
      2
    );
    const c = customer({
      status: 'RECHAZADO',
      round: { number: 2, status: 'REJECTED' },
      rounds: [rejected, round('SUPERSEDED', [['SUBMIT', 'A']])]
    });
    expect(currentRound(c)?.number).toBe(2);
    expect(rejectionOf(c)).toBe('Falta la constancia');
    const final = customer({ finalConsumer: true, round: null, rounds: [] });
    expect(currentRound(final)).toBeUndefined();
    expect(rejectionOf(final)).toBeNull();
  });

  it('shows a closed round as it happened and an open one with the stages it waits for', () => {
    const approved = timelineOf(
      round('APPROVED', [
        ['SUBMIT', 'A'],
        ['VALIDATE', 'B'],
        ['APPROVE', 'C']
      ])
    );
    expect(approved.map((item) => [item.kind, item.state, item.actor])).toEqual([
      ['SUBMIT', 'done', 'A'],
      ['VALIDATE', 'done', 'B'],
      ['APPROVE', 'done', 'C']
    ]);
    const review = timelineOf(
      round('OPEN', [
        ['SUBMIT', 'A'],
        ['EDIT', 'B']
      ])
    );
    expect(review.map((item) => [item.kind, item.state])).toEqual([
      ['SUBMIT', 'done'],
      ['EDIT', 'done'],
      ['VALIDATE', 'current'],
      ['APPROVE', 'pending']
    ]);
    expect(review[2].occurredAt).toBeNull();
    const approval = timelineOf(
      round('OPEN', [
        ['SUBMIT', 'A'],
        ['VALIDATE', 'B']
      ])
    );
    expect(approval.map((item) => [item.kind, item.state])).toEqual([
      ['SUBMIT', 'done'],
      ['VALIDATE', 'done'],
      ['APPROVE', 'current']
    ]);
    const rejected = timelineOf(
      round('REJECTED', [
        ['SUBMIT', 'A'],
        ['REJECT', 'B', 'No corresponde']
      ])
    );
    expect(rejected[1]).toMatchObject({ kind: 'REJECT', state: 'rejected', reason: 'No corresponde' });
    expect(timelineOf(round('SUPERSEDED', [['SUBMIT', 'A']]))).toHaveLength(1);
  });

  it('offers the accounts beside each role, as the supplier pickers do (BR-CLI-012)', () => {
    const account = (id: string, parentId: string, fields: Partial<AccountResponse> = {}): AccountResponse =>
      ({ id, code: id, name: id, parentId, role: 'POSTING', status: 'ACTIVE', ...fields }) as AccountResponse;
    const accounts = [
      account('112010102', '1120101'),
      account('112010101', '1120101'),
      account('112010103', '1120101', { status: 'INACTIVE' }),
      account('111010101', '1110101'),
      account('411010101', '4110101')
    ];
    const system = [
      { role: 'RECEIVABLES', account: { id: '112010102' } },
      { role: 'CASH', account: { id: '112010101' } },
      { role: 'SALES', account: null }
    ] as SystemAccountResponse[];
    expect(customerAccountOptions(accounts, 'RECEIVABLES', system, new Set(), null)?.map((o) => o.value)).toEqual(['112010102']);
    expect(customerAccountOptions(accounts, 'SALES', system, new Set(), null)).toEqual([]);
    expect(customerAccountOptions(accounts, 'SALES', system, new Set(), '411010101')?.map((o) => o.value)).toEqual(['411010101']);
    expect(customerAccountOptions(accounts, 'RECEIVABLES', null, new Set(), null)).toBeNull();
  });

  it('offers no IVA debit account to choose, only the one a customer was saved with (BR-CLI-012, 2026-11-24)', () => {
    const account = (id: string, parentId: string): AccountResponse =>
      ({ id, code: id, name: id, parentId, role: 'POSTING', status: 'ACTIVE' }) as AccountResponse;
    const accounts = [account('211020201', '2110202'), account('211020202', '2110202')];
    const system = [{ role: 'VAT_DEBIT', account: { id: '211020201' } }] as SystemAccountResponse[];
    expect(customerAccountOptions(accounts, 'VAT_DEBIT', system, new Set(), null)).toEqual([]);
    expect(customerAccountOptions(accounts, 'VAT_DEBIT', system, new Set(), '211020202')?.map((o) => o.value)).toEqual(['211020202']);
    expect(customerAccountOptions(accounts, 'VAT_DEBIT', null, new Set(), null)).toEqual([]);
  });
});

describe('what is owed back to a customer (UC-CLI-002, BR-SAL-050)', () => {
  it('shows only an amount above 0, and nothing when the API leaves it out', () => {
    expect(owedBack({ refundsOwed: 30000 })).toBe(30000);
    expect(owedBack({ refundsOwed: 0 })).toBeNull();
    expect(owedBack({ refundsOwed: null })).toBeNull();
    expect(owedBack({})).toBeNull();
  });
});
