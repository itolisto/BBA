import type { InstructionResponse } from '@bba/api';
import { describe, expect, it } from 'vitest';
import {
  differencesOf,
  expectedDifferences,
  halfUpBps,
  instructionInForce,
  isMonth,
  monthDates,
  proposeSaving,
  shiftMonth,
  voidState
} from './savings-rules';

const instruction = (month: string, state: string, extra: Partial<InstructionResponse> = {}): InstructionResponse =>
  ({
    id: `i-${month}-${state}`,
    effectiveMonth: month,
    state,
    baseSalary: 1_000_000,
    ordinary: 50_000,
    extraordinary: 0,
    employerContribution: 30_000,
    ...extra
  }) as InstructionResponse;

describe('halfUpBps', () => {
  it('rounds half up once, in integers', () => {
    expect(halfUpBps(1_000_050, 300)).toBe(30_002); // 300.015
    expect(halfUpBps(1_000_050, 500)).toBe(50_003); // 500.025
    expect(halfUpBps(1_000_000, 300)).toBe(30_000);
    expect(halfUpBps(0, 300)).toBe(0);
  });
});

describe('months', () => {
  it('knows a month and shifts it over a year end', () => {
    expect(isMonth('2026-03')).toBe(true);
    expect(isMonth('2026-13')).toBe(false);
    expect(isMonth('2026-3')).toBe(false);
    expect(isMonth(undefined)).toBe(false);
    expect(shiftMonth('2026-01', -1)).toBe('2025-12');
    expect(shiftMonth('2026-12', 1)).toBe('2027-01');
    expect(shiftMonth('2026-05', 0)).toBe('2026-05');
  });

  it('bounds a record date by the month and by today', () => {
    expect(monthDates('2026-02', '2026-12-19')).toEqual({ min: '2026-02-01', max: '2026-02-28' });
    expect(monthDates('2024-02', '2026-12-19')).toEqual({ min: '2024-02-01', max: '2024-02-29' });
    expect(monthDates('2026-12', '2026-12-19')).toEqual({ min: '2026-12-01', max: '2026-12-19' });
    expect(monthDates('2027-01', '2026-12-19')).toBeNull();
  });
});

describe('instructionInForce', () => {
  const history = [instruction('2026-10', 'SUSPENDIDA'), instruction('2026-07', 'HABILITADA'), instruction('2026-01', 'HABILITADA')];
  it('is the newest one whose month is not after the record month', () => {
    expect(instructionInForce(history, '2026-03')?.effectiveMonth).toBe('2026-01');
    expect(instructionInForce(history, '2026-08')?.effectiveMonth).toBe('2026-07');
    expect(instructionInForce(history, '2026-10')?.state).toBe('SUSPENDIDA');
    expect(instructionInForce(history, '2025-12')).toBeUndefined();
    expect(instructionInForce([], '2026-03')).toBeUndefined();
  });
});

describe('proposeSaving', () => {
  it("proposes an enabled instruction's amounts and the employer's 300 bps", () => {
    expect(proposeSaving(instruction('2026-01', 'HABILITADA', { baseSalary: 1_000_050, ordinary: 50_003 }), null)).toEqual({
      salary: 1_000_050,
      ordinary: 50_003,
      extraordinary: 0,
      employer: 30_002
    });
  });

  it('works from the typed salary when no instruction is enabled', () => {
    expect(proposeSaving(instruction('2026-01', 'SUSPENDIDA'), 1_000_000)).toEqual({
      salary: 1_000_000,
      ordinary: 30_000,
      extraordinary: 0,
      employer: 30_000
    });
    expect(proposeSaving(undefined, null)).toEqual({ salary: null, ordinary: null, extraordinary: null, employer: null });
  });
});

describe('expectedDifferences', () => {
  const enabled = instruction('2026-01', 'HABILITADA');
  const same = { salary: 1_000_000, ordinary: 50_000, extraordinary: 0, employer: 30_000 };

  it('finds none in what the instruction expects', () => {
    expect(expectedDifferences(enabled, same)).toEqual([]);
  });

  it('names each difference', () => {
    expect(expectedDifferences(enabled, { ...same, ordinary: 60_000 })).toEqual(['ORDINARY']);
    expect(expectedDifferences(enabled, { ...same, employer: 20_000 })).toEqual(['EMPLOYER']);
    expect(expectedDifferences(enabled, { ...same, employer: 0 })).toEqual(['EMPLOYER']);
    expect(expectedDifferences(enabled, { ...same, extraordinary: 270_001 })).toEqual(['EXTRAORDINARY_OVER_CAP', 'EXTRAORDINARY']);
    expect(expectedDifferences(enabled, { ...same, salary: 1_200_000, employer: 36_000 })).toEqual(['SALARY']);
  });

  it('compares with 300 bps of the salary when no instruction is enabled', () => {
    expect(expectedDifferences(undefined, { salary: 1_000_000, ordinary: 30_000, extraordinary: 0, employer: 30_000 })).toEqual([]);
    expect(expectedDifferences(instruction('2026-01', 'SUSPENDIDA'), same)).toEqual(['ORDINARY']);
  });

  it('waits for a salary', () => {
    expect(expectedDifferences(enabled, { ...same, salary: null })).toEqual([]);
  });
});

describe('differencesOf', () => {
  it('reads the answer, ignoring what it does not know', () => {
    expect(differencesOf({ differences: ['ORDINARY', 'WHATEVER', 'SALARY'] })).toEqual(['ORDINARY', 'SALARY']);
    expect(differencesOf({})).toEqual([]);
  });
});

describe('voidState', () => {
  it('says why a record is not voided', () => {
    expect(voidState({ status: 'REGISTRADO', createdBy: 'a' }, 'b')).toBe('OK');
    expect(voidState({ status: 'REGISTRADO', createdBy: 'a' }, 'a')).toBe('AUTHOR');
    expect(voidState({ status: 'REGISTRADO', createdBy: 'a', entryId: 'e' }, 'b')).toBe('POSTED');
    expect(voidState({ status: 'ANULADO', createdBy: 'a' }, 'b')).toBe('NONE');
  });
});
