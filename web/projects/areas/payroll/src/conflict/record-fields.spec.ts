import type {
  AttendanceRowItem,
  HeldCaseResponse,
  LabourFileResponse,
  MonthlyEntryRow,
  PayChangeResponse,
  PayrollSettingsResponse,
  RunDeductionResponse,
  RunSalaryAdvanceResponse
} from '@bba/api';
import { formatMoney } from '@bba/ui';
import { describe, expect, it } from 'vitest';
import { NOVELTY_KINDS } from '../attendance/attendance-rules';
import { type Snapshot, changedFields, conflictRows } from './record-conflict';
import {
  caseFields,
  changeFields,
  correctionPatch,
  deductionFields,
  entryFields,
  fileFields,
  isrFields,
  noveltyFields,
  rowFields,
  settingsFields,
  storedDeductions,
  typedDeductions,
  typedEntryFields,
  typedIsr,
  typedNovelties,
  typedRow,
  typedSettings
} from './record-fields';

const t = (key: string, params?: Record<string, unknown>) => (params ? `${key} ${Object.values(params).join(' ')}` : key);
const text = (snapshot: Snapshot, id: string) => snapshot.find((field) => field.id === id)?.text;

const settings: PayrollSettingsResponse = { version: 2, hourDivisor: 240, defaultFrequency: 'QUINCENAL', employerIgssNumber: null };

const row: AttendanceRowItem = {
  id: 'r1',
  fileId: 'f1',
  contractLineId: 'l1',
  date: '2026-07-01',
  employeeCode: 'E1',
  hours: 12_000,
  holiday: false,
  kind: 'TURNO',
  status: 'PRESENTE',
  restDay: true,
  start: '06:00',
  end: '18:00',
  version: 1
};

const entryRow: MonthlyEntryRow = {
  employeeId: 'f1',
  code: 'E1',
  overtimeAllowed: true,
  productivityAllowed: true,
  standing: { extraBonus: 25_000, productivity: 0 },
  entry: null
};

const advance: RunSalaryAdvanceResponse = {
  advanceId: 'a1',
  accountId: 'acc',
  number: 'ANT-1',
  amount: 10_000,
  discountDate: '2026-10-31',
  paymentNumber: 'PAG-1'
};

describe('what each dialog compares and shows (GEN-11)', () => {
  it('compares the settings as stored with what the form would send', () => {
    const typed = typedSettings({ hourDivisor: ' 232 ', defaultFrequency: 'QUINCENAL', employerIgssNumber: '  ' });
    expect(typed).toEqual({ hourDivisor: 232, defaultFrequency: 'QUINCENAL', employerIgssNumber: null });
    expect(changedFields(settingsFields(settings, t), settingsFields(typed, t))).toEqual(['hourDivisor']);
    expect(typedSettings({ hourDivisor: 'x', defaultFrequency: null, employerIgssNumber: '1' }).hourDivisor).toBe('x');
  });

  it('computes the attendance patch against the stored row it is given', () => {
    const raw = { status: 'PRESENTE', kind: 'TURNO', hours: '12', start: '06:00', end: '18:00' };
    expect(correctionPatch(typedRow(raw, row), row, 'r')).toEqual({ reason: 'r' });
    // Against a row another person moved, every value shown is written.
    const moved = { ...row, hours: 8000, status: 'AUSENCIA' as const, kind: 'RELEVO' as const, start: null, end: null };
    expect(correctionPatch(typedRow(raw, moved), moved, 'r')).toEqual({
      reason: 'r',
      hours: 12_000,
      status: 'PRESENTE',
      kind: 'TURNO',
      start: '06:00',
      end: '18:00'
    });
    const absent = typedRow({ ...raw, status: 'AUSENCIA', start: '6:00', end: 'x' }, row);
    expect(absent).toMatchObject({ hours: 0, restDay: false, start: '06:00', end: 'x' });
    expect(correctionPatch(absent, row, 'r')).toMatchObject({ hours: 0, restDay: false, status: 'AUSENCIA' });
    expect(typedRow({ ...raw, hours: 'abc' }, row).hours).toBe('abc');
    expect(changedFields(rowFields(row, t), rowFields(moved, t))).toEqual(['status', 'kind', 'hours', 'start', 'end']);
    expect(text(rowFields(row, t), 'restDay')).toBe('payroll.conflict.yes');
  });

  it('tells a monthly entry that appeared or went from the standing values', () => {
    const entry = {
      id: 'e',
      version: 1,
      overtimeHours: 0,
      extraBonus: 25_000,
      productivity: 0,
      savedAt: 'x',
      savedBy: 'u',
      status: 'BORRADOR' as const
    };
    const appeared = { ...entryRow, entry };
    expect(changedFields(entryFields(entryRow, t), entryFields(appeared, t))).toEqual(['entry']);
    expect(changedFields(entryFields(appeared, t), entryFields(entryRow, t))).toEqual(['entry']);
    const edited = { ...entryRow, entry: { ...entry, extraBonus: 30_000, support: 'Acta 1' } };
    expect(changedFields(entryFields(appeared, t), entryFields(edited, t))).toEqual(['extraBonus', 'support']);
    const typed = typedEntryFields({ hours: '', bonus: null, productivity: 500, agreement: ' A ', indicator: '', support: ' S ' }, t);
    expect(conflictRows(['entry', 'extraBonus', 'productivity', 'support'], entryFields(entryRow, t), typed)).toEqual([
      { id: 'entry', label: 'payroll.conflict.entry', first: 'payroll.conflict.entryNone', second: 'payroll.conflict.entrySaving' },
      { id: 'extraBonus', label: 'payroll.runs.entries.bonus', first: formatMoney(25_000), second: formatMoney(0) },
      { id: 'productivity', label: 'payroll.runs.entries.productivity', first: formatMoney(0), second: formatMoney(500) },
      { id: 'support', label: 'payroll.runs.entries.support', first: '—', second: 'S' }
    ]);
    expect(typedEntryFields({ hours: '2.5', bonus: 0, productivity: 0, agreement: '', indicator: '', support: '' }, t)[1].value).toBe(2500);
    expect(typedEntryFields({ hours: 'x', bonus: 0, productivity: 0, agreement: '', indicator: '', support: '' }, t)[1].value).toBe('x');
  });

  it('sees a novelty added, removed or edited, and sends nothing for a blank one', () => {
    const before = [{ kind: 'AUSENCIA_DIAS' as const, quantity: 1000, reason: 'Falta' }];
    const added = [...before, { kind: 'HORAS_DOBLES' as const, quantity: 2000, reason: 'Turno' }];
    expect(changedFields(noveltyFields(before, t), noveltyFields(before, t))).toEqual([]);
    expect(changedFields(noveltyFields(before, t), noveltyFields(added, t))).toEqual(['HORAS_DOBLES.quantity', 'HORAS_DOBLES.reason']);
    expect(changedFields(noveltyFields(before, t), noveltyFields([], t))).toEqual(['AUSENCIA_DIAS.quantity', 'AUSENCIA_DIAS.reason']);
    const blank = { quantity: '', reason: '' };
    const raw = {
      AUSENCIA_DIAS: { quantity: '1', reason: ' Falta ' },
      VACACION_DIAS: { quantity: '0', reason: 'x' },
      HORAS_EXTRA: { quantity: '3', reason: 'x' },
      HORAS_DOBLES: { quantity: 'dos', reason: '' }
    };
    // A fixed-salary file's overtime is not offered, so it is not sent.
    const typed = typedNovelties(
      NOVELTY_KINDS.filter((kind) => kind !== 'HORAS_EXTRA'),
      raw
    );
    expect(typed).toEqual([
      { kind: 'AUSENCIA_DIAS', quantity: 1000, reason: 'Falta' },
      { kind: 'HORAS_DOBLES', quantity: 'dos', reason: null }
    ]);
    expect(text(noveltyFields(typed, t), 'HORAS_DOBLES.quantity')).toBe('dos');
    expect(typedNovelties(NOVELTY_KINDS, { AUSENCIA_DIAS: blank, VACACION_DIAS: blank, HORAS_EXTRA: blank, HORAS_DOBLES: blank })).toEqual(
      []
    );
  });

  it('normalises the deductions as the body does, with the decision on each advance', () => {
    const raw = {
      judicial: null,
      courtOrder: 'x',
      loan: null,
      loanReference: 'x',
      feeMode: null,
      feeAmount: 5,
      feeReference: 'x',
      advances: { a1: { decision: null, reason: 'x' } }
    };
    const none = deductionFields(storedDeductions(null, [advance]), t);
    expect(changedFields(none, deductionFields(typedDeductions(raw, [advance]), t))).toEqual([]);

    const saved: RunDeductionResponse = {
      employeeId: 'f1',
      runVersion: 4,
      rowVersion: 2,
      advances: [],
      judicialAmount: 50_000,
      courtOrder: 'Oficio 1',
      loanAmount: 10_000,
      loanReference: 'Acta',
      feeMode: 'MONTO',
      feeAmount: 7500,
      feeReference: 'Acta 2'
    };
    const decided = { ...advance, decision: 'DIFERIR' as const, reason: 'Acuerdo' };
    const stored = deductionFields(storedDeductions(saved, [decided]), t);
    expect(changedFields(none, stored)).toEqual([
      'judicialAmount',
      'courtOrder',
      'loanAmount',
      'loanReference',
      'feeMode',
      'feeAmount',
      'feeReference',
      'advance.a1.decision',
      'advance.a1.reason'
    ]);
    const typed = typedDeductions(
      {
        judicial: 50_000,
        courtOrder: ' Oficio 1 ',
        loan: 10_000,
        loanReference: 'Acta',
        feeMode: 'MONTO',
        feeAmount: 7500,
        feeReference: 'Acta 2',
        advances: { a1: { decision: 'DIFERIR', reason: ' Acuerdo ' } }
      },
      [decided]
    );
    expect(changedFields(stored, deductionFields(typed, t))).toEqual([]);
    expect(typedDeductions({ ...raw, advances: { a1: { decision: 'DESCONTAR', reason: 'x' } } }, [decided]).advances[0].reason).toBeNull();
    // Claimed by another run: the form does not decide it.
    const claimed = { ...advance, claimedByRunNumber: 'PLA-9' };
    expect(typedDeductions(raw, [claimed]).advances[0].decision).toBeNull();
    expect(text(deductionFields(storedDeductions(null, [claimed]), t), 'advance.a1.decision')).toContain('PLA-9');
    // An advance that is new or gone is a change.
    expect(changedFields(deductionFields(storedDeductions(null, []), t), none)).toContain('advance.a1.decision');
  });

  it('sees an ISR entry appear, change and go', () => {
    const none = isrFields(null, t);
    const typed = typedIsr({ mode: 'OPERADOR', amount: 100, reference: ' C ' });
    expect(typed).toEqual({ mode: 'OPERADOR', amount: 100, reference: 'C' });
    expect(changedFields(none, isrFields(typed, t))).toEqual(['mode', 'amount', 'reference']);
    expect(changedFields(isrFields(typed, t), none)).toEqual(['mode', 'amount', 'reference']);
    expect(typedIsr({ mode: 'AUTOMATICO', amount: 100, reference: 'C' })).toEqual({ mode: 'AUTOMATICO', amount: null, reference: null });
    expect(text(none, 'mode')).toBe('payroll.conflict.entryNone');
  });

  it('lists what moved on a pay change, a held case and a labour file', () => {
    const change = { status: 'PENDIENTE', amount: 1, effectiveFrom: '2026-11-16', previousAmount: null, support: 's', revision: 1 };
    const resent = { ...change, amount: 2, revision: 2 };
    expect(changedFields(changeFields(change as PayChangeResponse, t), changeFields(resent as PayChangeResponse, t))).toEqual([
      'amount',
      'revision'
    ]);

    const held = { stage: 'CONTABILIDAD', runStatus: 'APROBADA', note: 'n', askNote: null, outcome: null, answerNote: null };
    const asked = { ...held, askNote: '¿Por qué?', answerNote: 'Sí', outcome: 'CONFIRMAR' };
    expect(changedFields(caseFields(held as HeldCaseResponse, t), caseFields(asked as HeldCaseResponse, t))).toEqual([
      'askNote',
      'outcome',
      'answerNote'
    ]);

    const file = { status: 'ACTIVO', scheme: 'TURNOS', hireDate: '2026-01-01', postAssignments: [] };
    const posted = {
      ...file,
      postAssignments: [{ contractLineId: 'l', contractReference: 'CS-1', lineNumber: 2, validFrom: '2026-02-01' }]
    };
    const fields = fileFields(posted as unknown as LabourFileResponse, t);
    expect(changedFields(fileFields(file as unknown as LabourFileResponse, t), fields)).toEqual(['post']);
    expect(text(fields, 'post')).toBe('CS-1-2 · 01/02/2026');
  });
});
