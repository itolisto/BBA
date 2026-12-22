import { describe, expect, it } from 'vitest';
import {
  employeesText,
  fieldsOf,
  instalmentValid,
  isEffectiveDay,
  loanBounds,
  needsEnd,
  nextEffectiveDate,
  ownPaper,
  previousEffectiveDate,
  proposalBody,
  requestActions,
  spanDays,
  typedBackMatches
} from './changes-rules';

describe('the date of a pay change (BR-PRL-042)', () => {
  it('is the 1st or the 16th of a month', () => {
    expect(isEffectiveDay('2026-12-01')).toBe(true);
    expect(isEffectiveDay('2026-12-16')).toBe(true);
    expect(isEffectiveDay('2026-12-15')).toBe(false);
    expect(isEffectiveDay('2026-12-31')).toBe(false);
    expect(isEffectiveDay('2026-13-01')).toBe(false);
    expect(isEffectiveDay('')).toBe(false);
    expect(isEffectiveDay(null)).toBe(false);
  });

  it('opens a proposal on the next 1st or 16th, today included', () => {
    expect(nextEffectiveDate('2026-12-01')).toBe('2026-12-01');
    expect(nextEffectiveDate('2026-12-02')).toBe('2026-12-16');
    expect(nextEffectiveDate('2026-12-16')).toBe('2026-12-16');
    expect(nextEffectiveDate('2026-12-17')).toBe('2027-01-01');
    expect(nextEffectiveDate('2026-06-20')).toBe('2026-07-01');
  });
});

describe('a loan (BR-PRL-046)', () => {
  it('bounds the instalment between the principal over 24 and over 5, rounded up', () => {
    expect(loanBounds(1_200_000)).toEqual({ minimum: 50_000, maximum: 240_000 });
    expect(loanBounds(1_000_001)).toEqual({ minimum: 41_667, maximum: 200_001 });
    expect(loanBounds(1)).toEqual({ minimum: 1, maximum: 1 });
  });

  it('accepts only an instalment within the bounds', () => {
    expect(instalmentValid(1_200_000, 49_999)).toBe(false);
    expect(instalmentValid(1_200_000, 50_000)).toBe(true);
    expect(instalmentValid(1_200_000, 240_000)).toBe(true);
    expect(instalmentValid(1_200_000, 240_001)).toBe(false);
    expect(instalmentValid(null, 100)).toBe(false);
    expect(instalmentValid(1_200_000, null)).toBe(false);
    expect(instalmentValid(0, 0)).toBe(false);
  });
});

describe('the approval of a pay change (BR-PRL-042, BR-APR-002)', () => {
  it('matches the salary typed back with the proposed one to the cent', () => {
    expect(typedBackMatches(450_000, 450_000)).toBe(true);
    expect(typedBackMatches(450_001, 450_000)).toBe(false);
    expect(typedBackMatches(null, 450_000)).toBe(false);
    expect(typedBackMatches(undefined, 450_000)).toBe(false);
    expect(typedBackMatches(4500.5, 4500.5)).toBe(false);
  });

  it('bars the author of the paper', () => {
    expect(ownPaper('u1', 'u1')).toBe(true);
    expect(ownPaper('u1', 'u2')).toBe(false);
    expect(ownPaper(null, 'u2')).toBe(false);
    expect(ownPaper('u1', undefined)).toBe(false);
  });
});

describe('the body of a proposal (UC-PRL-051)', () => {
  const base = {
    kind: 'SUELDO',
    effectiveFrom: '2026-12-16',
    support: '  Aumento por desempeño ',
    amount: 480_000,
    principal: 1_200_000,
    optIn: true,
    agreement: ' Convenio ',
    indicator: ' Ventas '
  };

  it('takes only the fields of the kind', () => {
    expect(fieldsOf('COTIZACION_INCENTIVO')).toEqual({ amount: false, principal: false, optIn: true, agreement: false });
    expect(proposalBody(base)).toEqual({ kind: 'SUELDO', effectiveFrom: '2026-12-16', support: 'Aumento por desempeño', amount: 480_000 });
    expect(proposalBody({ ...base, kind: 'COTIZACION_INCENTIVO' })).toEqual({
      kind: 'COTIZACION_INCENTIVO',
      effectiveFrom: '2026-12-16',
      support: 'Aumento por desempeño',
      optIn: true
    });
    expect(proposalBody({ ...base, kind: 'PRESTAMO' })).toMatchObject({ principal: 1_200_000, amount: 480_000 });
    expect(proposalBody({ ...base, kind: 'INCENTIVO_PRODUCTIVIDAD' })).toMatchObject({ agreement: 'Convenio', indicator: 'Ventas' });
    expect(proposalBody({ ...base, kind: 'COMISION' })).not.toHaveProperty('agreement');
  });
});

describe('a staff document (UC-PRL-056)', () => {
  it('counts the calendar days of the span, both ends included', () => {
    expect(spanDays('2027-02-08', '2027-02-10')).toBe(3);
    expect(spanDays('2027-02-08', '2027-02-08')).toBe(1);
    expect(spanDays('2026-12-30', '2027-01-02')).toBe(4);
    expect(spanDays('2027-02-10', '2027-02-08')).toBeNull();
    expect(spanDays('2027-02-10', '')).toBeNull();
  });

  it('asks for an end date in every kind but the contract', () => {
    expect(needsEnd('CONTRATO')).toBe(false);
    expect(needsEnd('SUSPENSION')).toBe(true);
  });
});

describe('the employees a refusal names', () => {
  it('joins a list and keeps a text', () => {
    expect(employeesText(['G-0001', 'A-0002'])).toBe('G-0001, A-0002');
    expect(employeesText('G-0001')).toBe('G-0001');
    expect(employeesText(undefined)).toBe('');
  });
});

describe('the actions a request offers (BR-PRL-077, BR-PRL-078)', () => {
  const hr = (userId: string) => ({ userId, can: (code: string) => code === 'payroll.employee' });
  const boss = (userId: string) => ({ userId, can: (code: string) => code === 'payroll_change.approve' });
  const both = (userId: string) => ({ userId, can: () => true });

  it('lets only the proposer complete or discard a draft and correct a returned request', () => {
    expect(requestActions({ type: 'PAY', status: 'BORRADOR', author: 'a' }, hr('a')).actions).toEqual(['complete', 'discard']);
    expect(requestActions({ type: 'FILE', status: 'DEVUELTA', author: 'a' }, hr('a')).actions).toEqual(['correct']);
    expect(requestActions({ type: 'DOC', status: 'DEVUELTA', author: 'a' }, hr('a')).actions).toEqual(['correct']);
    expect(requestActions({ type: 'PAY', status: 'BORRADOR', author: 'a' }, hr('b')).actions).toEqual([]);
    expect(requestActions({ type: 'PAY', status: 'DEVUELTA', author: 'a' }, boss('a')).actions).toEqual([]);
  });

  it('offers authorise, return and close on a pending request, a document only authorise and return', () => {
    expect(requestActions({ type: 'FILE', status: 'PENDIENTE', author: 'a' }, boss('b'))).toEqual({
      actions: ['approve', 'return', 'close'],
      own: false
    });
    expect(requestActions({ type: 'DOC', status: 'PENDIENTE', author: 'a' }, boss('b')).actions).toEqual(['approve', 'return']);
    expect(requestActions({ type: 'PAY', status: 'PENDIENTE', author: 'a' }, hr('a')).actions).toEqual([]);
  });

  it('keeps the proposer from deciding: the buttons show, flagged own', () => {
    expect(requestActions({ type: 'PAY', status: 'PENDIENTE', author: 'a' }, both('a')).own).toBe(true);
  });

  it('offers nothing on a decided request', () => {
    for (const status of ['APROBADO', 'AUTORIZADA', 'RECHAZADO', 'NO_AUTORIZADA', 'DESCARTADA'])
      expect(requestActions({ type: 'PAY', status, author: 'a' }, both('b')).actions).toEqual([]);
  });
});

describe('previousEffectiveDate', () => {
  it('is the latest 1st or 16th on or before the day', () => {
    expect(previousEffectiveDate('2026-12-21')).toBe('2026-12-16');
    expect(previousEffectiveDate('2026-12-16')).toBe('2026-12-16');
    expect(previousEffectiveDate('2026-12-15')).toBe('2026-12-01');
    expect(previousEffectiveDate('2026-01-01')).toBe('2026-01-01');
  });
});
