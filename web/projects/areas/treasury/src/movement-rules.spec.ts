import type { AccountResponse, BankAccountResponse, BankMovementResponse } from '@bba/api';
import {
  type MovementForm,
  bankBalance,
  balancesByCode,
  counterpartOptions,
  destinationOptions,
  movementFieldErrorKey,
  movementListQuery,
  movementPageOf,
  movementSortOf,
  recordBody,
  sideOf
} from './movement-rules';

const A = '0193c1a0-2b00-7a10-8c01-0000000000a1';
const B = '0193c1a0-2b00-7a10-8c01-0000000000b2';

describe('sideOf (UC-TRE-005 step 5)', () => {
  const movement = (kind: BankMovementResponse['kind'], destination: string | null = null) =>
    ({ kind, destinationBankAccount: destination ? { id: destination, name: 'B', bankName: 'BAC', active: true } : null }) as Pick<
      BankMovementResponse,
      'kind' | 'destinationBankAccount'
    >;

  it('puts deposits and bank credit notes under Entrada, bank debit notes under Salida', () => {
    expect(sideOf(movement('DEPOSITO'), null)).toBe('in');
    expect(sideOf(movement('NOTA_CREDITO_BANCARIA'), A)).toBe('in');
    expect(sideOf(movement('NOTA_DEBITO_BANCARIA'), null)).toBe('out');
    expect(sideOf(movement('NOTA_DEBITO_BANCARIA'), A)).toBe('out');
  });

  it('puts a transfer under Salida, except on the list of its receiving account', () => {
    expect(sideOf(movement('TRANSFERENCIA', B), null)).toBe('out');
    expect(sideOf(movement('TRANSFERENCIA', B), A)).toBe('out');
    expect(sideOf(movement('TRANSFERENCIA', B), B)).toBe('in');
  });
});

describe('list state in the URL (UC-TRE-005)', () => {
  it('reads the sort and the page, falling back to the defaults', () => {
    expect(movementSortOf('amount')).toBe('amount');
    expect(movementSortOf('-amount')).toBe('-amount');
    expect(movementSortOf('concept')).toBe('-date');
    expect(movementSortOf(undefined)).toBe('-date');
    expect(movementPageOf('2')).toBe(2);
    expect(movementPageOf('-1')).toBe(1);
  });

  it('builds the query the API whitelists, leaving out what it would refuse', () => {
    expect(movementListQuery({}, 50)).toEqual({ sort: '-date', page: 1, size: 50 });
    expect(
      movementListQuery(
        { cuenta: A, tipo: 'TRANSFERENCIA', estado: 'ANULADO', desde: '2026-11-01', hasta: '2026-11-30', orden: 'date', pagina: '3' },
        50
      )
    ).toEqual({
      bankAccountId: A,
      kind: ['TRANSFERENCIA'],
      status: ['ANULADO'],
      from: '2026-11-01',
      to: '2026-11-30',
      sort: 'date',
      page: 3,
      size: 50
    });
    expect(movementListQuery({ cuenta: 'abc', tipo: 'RETIRO', estado: 'OTHER', desde: '01/11/2026' }, 50)).toEqual({
      sort: '-date',
      page: 1,
      size: 50
    });
    expect(movementListQuery({ desde: '2026-11-30', hasta: '2026-11-01' }, 50)).toEqual({
      from: '2026-11-30',
      sort: '-date',
      page: 1,
      size: 50
    });
  });
});

describe('recordBody (UC-TRE-007)', () => {
  const form: MovementForm = {
    kind: 'DEPOSITO',
    bankAccountId: A,
    date: '2026-11-22',
    amount: 500000,
    bankReference: ' BOL-1 ',
    concept: ' Depósito de efectivo ',
    counterpartAccountId: 'cash',
    destinationBankAccountId: B,
    branchId: null,
    costCenterId: 'cc1',
    businessLineId: null,
    projectId: null
  };

  it('sends the other account of a deposit, trimmed texts and only the dimensions picked', () => {
    expect(recordBody(form)).toEqual({
      kind: 'DEPOSITO',
      bankAccountId: A,
      date: '2026-11-22',
      amount: 500000,
      bankReference: 'BOL-1',
      concept: 'Depósito de efectivo',
      counterpartAccountId: 'cash',
      costCenterId: 'cc1'
    });
  });

  it('sends the receiving account of a transfer and never the other account', () => {
    const body = recordBody({ ...form, kind: 'TRANSFERENCIA', costCenterId: null });
    expect(body.destinationBankAccountId).toBe(B);
    expect('counterpartAccountId' in body).toBe(false);
    expect('costCenterId' in body).toBe(false);
  });
});

describe('pickers (BR-TRE-004, BR-TRE-005)', () => {
  const account = (id: string, role: 'GROUP' | 'POSTING', status: 'ACTIVE' | 'INACTIVE'): AccountResponse =>
    ({ id, code: id, name: `Cuenta ${id}`, role, status }) as AccountResponse;
  const bank = (id: string, active: boolean): BankAccountResponse =>
    ({
      id,
      name: `Banco ${id}`,
      bankName: 'BI',
      active,
      ledgerAccount: { id: `l-${id}`, code: `11102010${id}`, name: 'x', status: 'ACTIVE' }
    }) as BankAccountResponse;

  it('offers active posting accounts but the bank accounts’ ledger accounts', () => {
    const options = counterpartOptions(
      [
        account('cash', 'POSTING', 'ACTIVE'),
        account('l-1', 'POSTING', 'ACTIVE'),
        account('g', 'GROUP', 'ACTIVE'),
        account('old', 'POSTING', 'INACTIVE')
      ],
      new Set(['l-1', 'l-2'])
    );
    expect(options.map((option) => option.value)).toEqual(['cash']);
  });

  it('offers as destination the other active bank accounts', () => {
    const options = destinationOptions([bank('1', true), bank('2', true), bank('3', false)], '1');
    expect(options.map((option) => option.value)).toEqual(['2']);
  });
});

describe('movementFieldErrorKey', () => {
  it('uses the movement’s own words where they help', () => {
    expect(movementFieldErrorKey('counterpartAccountId', 'REFERENCE_NOT_ALLOWED')).toBe(
      'treasury.movementErrors.counterpartAccountId.REFERENCE_NOT_ALLOWED'
    );
    expect(movementFieldErrorKey('bankReference', 'TOO_LONG')).toBe('core.fieldErrors.TOO_LONG');
  });
});

describe('balances (UC-TRE-001, UC-TRE-002)', () => {
  it('reads the closing balance, zero for an account with no row', () => {
    const balances = balancesByCode([{ code: '111020101', closingDebit: 700000, closingCredit: 200000 }]);
    expect(bankBalance(balances, '111020101')).toBe(500000);
    expect(bankBalance(balances, '111020102')).toBe(0);
  });
});
