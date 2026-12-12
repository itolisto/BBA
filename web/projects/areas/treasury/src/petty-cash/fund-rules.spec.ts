import type { PettyCashFundResponse } from '@bba/api';
import { describe, expect, it } from 'vitest';
import { closeBlock, fundActionsOf, fundChangeBody, fundCreateBody, fundLacks, fundListQuery, fundStatusOf } from './fund-rules';

const fund = (over: Partial<PettyCashFundResponse> = {}): PettyCashFundResponse =>
  ({
    id: 'f',
    name: 'Caja de Zona 10',
    account: { id: 'a', code: '111010101', name: 'Caja chica' },
    branch: { id: 'b', code: '01', name: 'Central' },
    custodian: { id: 'u1', code: null, name: 'Ana' },
    amount: 500_000,
    status: 'ACTIVO',
    ledgerBalance: 500_000,
    openVouchers: 0,
    version: 1,
    ...over
  }) as PettyCashFundResponse;

const only =
  (...codes: string[]) =>
  (code: string) =>
    codes.includes(code);

describe('the funds list (UC-TRE-032)', () => {
  it('lands on the active funds, and `todos` lists every one', () => {
    expect(fundListQuery({}, 50)).toEqual({ status: 'ACTIVO', sort: 'name', page: 1, size: 50 });
    expect(fundListQuery({ estado: 'todos' }, 50)).toEqual({ sort: 'name', page: 1, size: 50 });
    expect(fundListQuery({ estado: 'CERRADO', orden: '-amount', pagina: '3' }, 20)).toEqual({
      status: 'CERRADO',
      sort: '-amount',
      page: 3,
      size: 20
    });
    expect(fundStatusOf('NOPE')).toBeNull();
  });

  it('drops a sort the API does not know', () => {
    expect(fundListQuery({ orden: 'custodian' }, 50).sort).toBe('name');
  });
});

describe('the fund bodies (UC-TRE-034, UC-TRE-035)', () => {
  it('trims the name on create', () => {
    expect(fundCreateBody({ name: ' Caja ', accountId: 'a', branchId: 'b', custodianUserId: 'u', amount: 100 })).toEqual({
      name: 'Caja',
      accountId: 'a',
      branchId: 'b',
      custodianUserId: 'u',
      amount: 100
    });
  });

  it('sends only what changed, and nothing when nothing did', () => {
    const current = fund();
    expect(fundChangeBody(current, { name: 'Caja de Zona 10', custodianUserId: 'u1', amount: 500_000 })).toEqual({});
    expect(fundChangeBody(current, { name: ' Caja nueva ', custodianUserId: 'u2', amount: 600_000 })).toEqual({
      name: 'Caja nueva',
      custodianUserId: 'u2',
      amount: 600_000
    });
  });
});

describe('what a fund offers (BR-TRE-019, BR-PAY-048)', () => {
  it('says what the box lacks', () => {
    expect(fundLacks(fund({ ledgerBalance: 120_000 }))).toBe(380_000);
    expect(fundLacks(fund({ ledgerBalance: 900_000 }))).toBe(0);
  });

  it('blocks the close while a balance or an open voucher remains', () => {
    expect(closeBlock(fund())).toBe('balance');
    expect(closeBlock(fund({ ledgerBalance: 0, openVouchers: 10 }))).toBe('open');
    expect(closeBlock(fund({ ledgerBalance: 0 }))).toBeNull();
    expect(closeBlock(fund({ status: 'CERRADO' }))).toBeNull();
  });

  it('offers each action by permission and by what the fund holds', () => {
    const all = () => true;
    expect(fundActionsOf(fund({ ledgerBalance: 100, openVouchers: 50 }), all)).toEqual({
      edit: true,
      close: true,
      record: true,
      replenish: true,
      restore: true
    });
    expect(fundActionsOf(fund(), all)).toMatchObject({ replenish: false, restore: false });
    expect(fundActionsOf(fund(), only('petty_cash.read'))).toEqual({
      edit: false,
      close: false,
      record: false,
      replenish: false,
      restore: false
    });
    expect(fundActionsOf(fund({ status: 'CERRADO', openVouchers: 5, ledgerBalance: 0 }), all)).toEqual({
      edit: false,
      close: false,
      record: false,
      replenish: false,
      restore: false
    });
  });
});
